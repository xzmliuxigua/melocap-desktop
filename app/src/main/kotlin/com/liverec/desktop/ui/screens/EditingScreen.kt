package com.liverec.desktop.ui.screens

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.editing.ClipProjectEntry
import com.liverec.desktop.editing.EditingExportController
import com.liverec.desktop.editing.EditingStorage
import com.liverec.desktop.editing.ExportPhase
import com.liverec.desktop.editing.FilmEntry
import com.liverec.desktop.editing.FilmExporter
import com.liverec.desktop.editing.cleanProjectName
import com.liverec.desktop.editing.listFilms
import com.liverec.desktop.export.ExportLibrary
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.player.PlaybackRequest
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 剪辑专区：**草稿列表 + 成片库**。
 *
 * ## 为什么草稿和成片在同一页，却分成两块
 *
 * 用户找草稿的时候想的是「我那个还没剪完的」，找成片的时候想的是「我上周导出的」。
 * 两件事的心智模型不一样，混成一个列表会让两边都难扫。
 *
 * 更关键的是：**删草稿绝不能连成片一起删**。成片落在 `films/`（跟草稿目录平级），
 * 就是这个规则的物理保证 —— 不是靠这里写对一次删除逻辑。
 *
 * ## 成片的日期为什么单独占一列
 *
 * 用户原话「日期也要标注上」。文件名里钉着导出时刻（见 `FilmLibrary`），
 * 这里把它显示出来，而且**排在名字前面** —— 他要按日期扫。
 */
@Composable
fun EditingScreen(
    onOpenEditor: (String) -> Unit,
    onRequestPlay: (PlaybackRequest) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var refreshToken by remember { mutableIntStateOf(0) }
    var projects by remember { mutableStateOf<List<ClipProjectEntry>>(emptyList()) }
    var films by remember { mutableStateOf<List<FilmEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    var showNewDialog by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<ClipProjectEntry?>(null) }
    var deletingProject by remember { mutableStateOf<ClipProjectEntry?>(null) }
    var deletingFilm by remember { mutableStateOf<FilmEntry?>(null) }

    val jobs by EditingExportController.jobs.collectAsState()

    LaunchedEffect(refreshToken) {
        loading = true
        val (loadedProjects, loadedFilms) = withContext(Dispatchers.IO) {
            val store = EditingStorage.projects()
            // 成片现在落在**统一导出目录**（和高光切片同住一屋），
            // 这一页要跟着改，否则这里会一直空着
            val filmsDir = ExportLibrary.root().apply { mkdirs() }
            // 上一次被杀进程留下的半截成片，趁进页面时清掉
            runCatching { FilmExporter.sweepFilms(filmsDir) }
            store.list() to listFilms(filmsDir)
        }
        projects = loadedProjects
        films = loadedFilms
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
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "剪辑专区",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppleColors.LabelPrimary,
                    letterSpacing = (-0.3).sp,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${projects.size} 个草稿 · ${films.size} 部成片",
                    fontSize = 11.sp,
                    color = AppleColors.LabelSecondary,
                    style = TabularNumberStyle,
                )
            }

            OutlinedButton(onClick = { refreshToken++ }) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("刷新")
            }
            Spacer(modifier = Modifier.width(8.dp))
            Button(onClick = { showNewDialog = true }) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("新建剪辑")
            }
        }

        if (loading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = AppleColors.SystemGreen, strokeWidth = 2.dp)
            }
            return@Column
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                SectionHeader(
                    title = "进行中的剪辑",
                    subtitle = "双击进入工作台",
                )
            }

            if (projects.isEmpty()) {
                item {
                    EmptyHint(
                        text = "还没有草稿。点右上角「新建剪辑」，把录好的几场拼成一部成片。",
                    )
                }
            } else {
                items(projects, key = { it.id }) { entry ->
                    ProjectCard(
                        entry = entry,
                        running = jobs.any { it.projectId == entry.id && it.phase == ExportPhase.RUNNING },
                        onOpen = { onOpenEditor(entry.id) },
                        onRename = { renaming = entry },
                        onDelete = { deletingProject = entry },
                    )
                }
            }

            item {
                Spacer(modifier = Modifier.height(6.dp))
                SectionHeader(
                    title = "成片",
                    subtitle = "导出的视频都集中在这里，按导出日期排",
                )
            }

            if (films.isEmpty()) {
                item { EmptyHint(text = "还没有成片。草稿里点「导出成片」，结果会出现在这里。") }
            } else {
                items(films, key = { it.file.absolutePath }) { film ->
                    FilmCard(
                        film = film,
                        onPlay = {
                            if (film.isPlayable) {
                                onRequestPlay(
                                    PlaybackRequest(
                                        files = listOf(film.file),
                                        sessionDir = null,
                                        title = film.name,
                                        subtitle = Format.formatBytes(film.sizeBytes),
                                    ),
                                )
                            }
                        },
                        onOpenFolder = { DesktopUtils.openDirectory(film.file.parentFile) },
                        onDelete = { deletingFilm = film },
                    )
                }
            }
        }
    }

    if (showNewDialog) {
        NewProjectDialog(
            onDismiss = { showNewDialog = false },
            onCreate = { name ->
                scope.launch {
                    val id = withContext(Dispatchers.IO) {
                        EditingStorage.projects().create(name, System.currentTimeMillis())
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

    deletingFilm?.let { film ->
        ConfirmDialog(
            title = "删除这部成片？",
            body = "「${film.name}」会被永久删除，删掉之后找不回来。",
            confirmText = "删除成片",
            onDismiss = { deletingFilm = null },
            onConfirm = {
                scope.launch {
                    withContext(Dispatchers.IO) { film.file.delete() }
                    deletingFilm = null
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
        Text(text = subtitle, fontSize = 10.sp, color = AppleColors.LabelTertiary)
        Spacer(modifier = Modifier.width(10.dp))
        HorizontalDivider(modifier = Modifier.weight(1f), color = AppleColors.HairlineBorder, thickness = 0.8.dp)
    }
}

@Composable
private fun EmptyHint(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppDimens.RadiusCard)
            .background(AppleColors.CardBackground)
            .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard)
            .padding(horizontal = 16.dp, vertical = 20.dp),
    ) {
        Text(text = text, fontSize = 11.sp, color = AppleColors.LabelSecondary)
    }
}

@Composable
private fun ProjectCard(
    entry: ClipProjectEntry,
    running: Boolean,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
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
            modifier = Modifier
                .fillMaxWidth()
                .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard)
                .clickable(onClick = onOpen),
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
                        .background(AppleColors.SystemGreen.copy(alpha = 0.10f)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (running) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = AppleColors.SystemGreen,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.ContentCut,
                            contentDescription = null,
                            tint = AppleColors.SystemGreen,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.project.name,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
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
                        fontSize = 10.sp,
                        color = AppleColors.LabelSecondary,
                        style = TabularNumberStyle,
                    )
                }

                if (running) {
                    Text(
                        text = "导出中",
                        fontSize = 10.sp,
                        color = AppleColors.SystemGreen,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }

                TextButton(onClick = onRename) { Text("改名", fontSize = 11.sp) }
                TextButton(onClick = onDelete) {
                    Text("删除", fontSize = 11.sp, color = AppleColors.SystemRed)
                }
            }
        }
    }
}

@Composable
private fun FilmCard(
    film: FilmEntry,
    onPlay: () -> Unit,
    onOpenFolder: () -> Unit,
    onDelete: () -> Unit,
) {
    ContextMenuArea(
        items = {
            listOf(
                ContextMenuItem("播放") { onPlay() },
                ContextMenuItem("在资源管理器中打开") { onOpenFolder() },
                ContextMenuItem("删除成片") { onDelete() },
            )
        },
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
            shape = AppDimens.RadiusCard,
            colors = CardDefaults.cardColors(containerColor = AppleColors.CardBackground),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // 日期单独占一块，排在最前面 —— 用户按日期扫这个库
                Column(
                    modifier = Modifier
                        .width(76.dp)
                        .clip(AppDimens.RadiusControl)
                        .background(AppleColors.SurfaceElevated)
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = SimpleDateFormat("MM-dd", Locale.getDefault())
                            .format(Date(film.createdAtMillis)),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppleColors.LabelPrimary,
                        style = TabularNumberStyle,
                    )
                    Text(
                        text = SimpleDateFormat("HH:mm", Locale.getDefault())
                            .format(Date(film.createdAtMillis)),
                        fontSize = 10.sp,
                        color = AppleColors.LabelSecondary,
                        style = TabularNumberStyle,
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = film.name,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = AppleColors.LabelPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    if (film.isPlayable) {
                        Text(
                            text = Format.formatBytes(film.sizeBytes),
                            fontSize = 10.sp,
                            color = AppleColors.LabelSecondary,
                            style = TabularNumberStyle,
                        )
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = AppleColors.SystemOrange,
                                modifier = Modifier.size(12.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "没导成（0 字节）",
                                fontSize = 10.sp,
                                color = AppleColors.SystemOrange,
                            )
                        }
                    }
                }

                OutlinedButton(onClick = onPlay, enabled = film.isPlayable) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("播放")
                }
                TextButton(onClick = onOpenFolder) { Text("打开位置", fontSize = 11.sp) }
                TextButton(onClick = onDelete) {
                    Text("删除", fontSize = 11.sp, color = AppleColors.SystemRed)
                }
            }
        }
    }
}

@Composable
private fun NewProjectDialog(onDismiss: () -> Unit, onCreate: (String) -> Unit) {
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
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "建好之后会直接进工作台，在那儿加素材。",
                    fontSize = 10.sp,
                    color = AppleColors.LabelTertiary,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(name.ifBlank { "未命名剪辑" }) },
            ) { Text("建好并进入") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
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
            Button(onClick = { onConfirm(name.ifBlank { initial }) }) { Text("保存") }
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
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = AppleColors.SystemRed,
                ),
            ) { Text(confirmText) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        containerColor = AppleColors.CardBackground,
    )
}
