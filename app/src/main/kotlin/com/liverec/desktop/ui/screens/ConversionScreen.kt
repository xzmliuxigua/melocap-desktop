package com.liverec.desktop.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.editing.EditingExportController
import com.liverec.desktop.editing.ExportJob
import com.liverec.desktop.editing.ExportPhase
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.postprocess.ConvertPhase
import com.liverec.desktop.postprocess.ConvertTask
import com.liverec.desktop.postprocess.ConversionController
import com.liverec.desktop.translate.SubtitleService
import com.liverec.desktop.translate.SubtitleTaskState
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.components.*
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.TabularNumberStyle

@Composable
fun ConversionScreen() {
    val tasks by ConversionController.tasks.collectAsState()
    val exportJobs by EditingExportController.jobs.collectAsState()
    val subtitleJobs by SubtitleService.jobs.collectAsState()
    val config by MonitorHost.config.collectAsState()
    ConversionWorkbench(
        tasks = tasks,
        maxConcurrent = config.maxConcurrentConversions,
        onConcurrencyChange = { n -> MonitorHost.store.updateConfig { it.copy(maxConcurrentConversions = n) } },
        onCancelAll = {
            ConversionController.cancelAll()
            exportJobs.filter { it.phase == ExportPhase.RUNNING }.forEach { EditingExportController.cancel(it.id) }
            subtitleJobs.filterValues { it.busy }.keys.forEach { SubtitleService.cancelKey(it) }
        },
        onClearHistory = {
            ConversionController.clearFinished()
            exportJobs.filter { it.phase != ExportPhase.RUNNING }.forEach { EditingExportController.dismiss(it.id) }
        },
        onRemove = ConversionController::remove,
        onCancel = ConversionController::cancel,
        onRetry = { task -> ConversionController.retry(task.id) },
        onOpenFolder = { task -> DesktopUtils.openDirectory(task.sessionDir) },
        onPlayOutput = { task ->
            task.outputFile?.let { out ->
                val ass = com.liverec.desktop.recorder.RecordingStorage.danmakuAssIn(task.sessionDir)
                    .takeIf { f -> f.isFile }
                DesktopUtils.playVideoWithDanmaku(
                    videoFile = out,
                    assFile = externalPlayerAssFor(out, ass),
                    customPlayerPath = config.customPlayerPath,
                    autoLoadDanmaku = config.autoLoadDanmaku,
                )
            }
        },
        exportJobs = exportJobs,
        subtitleJobs = subtitleJobs,
        onCancelExport = EditingExportController::cancel,
        onDismissExport = EditingExportController::dismiss,
        onCancelSubtitle = SubtitleService::cancelKey,
        onOpenPath = { folder -> DesktopUtils.openDirectory(folder) },
        onPlayFile = { out ->
            DesktopUtils.playVideoWithDanmaku(
                videoFile = out,
                assFile = externalPlayerAssFor(out, null),
                customPlayerPath = config.customPlayerPath,
                autoLoadDanmaku = config.autoLoadDanmaku,
            )
        },
    )
}

/** Presentation only: callbacks retain controller task IDs, room overrides and media ownership. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ConversionWorkbench(
    tasks: List<ConvertTask>,
    maxConcurrent: Int,
    onConcurrencyChange: (Int) -> Unit,
    onCancelAll: () -> Unit,
    onClearHistory: () -> Unit,
    onRemove: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (ConvertTask) -> Unit,
    onOpenFolder: (ConvertTask) -> Unit,
    onPlayOutput: (ConvertTask) -> Unit,
    modifier: Modifier = Modifier,
    exportJobs: List<ExportJob> = emptyList(),
    subtitleJobs: Map<String, SubtitleTaskState> = emptyMap(),
    onCancelExport: (String) -> Unit = {},
    onDismissExport: (String) -> Unit = {},
    onCancelSubtitle: (String) -> Unit = {},
    onOpenPath: (java.io.File) -> Unit = {},
    onPlayFile: (java.io.File) -> Unit = {},
) {
    val summary = conversionSummary(tasks)
    val unifiedSummary = unifiedTaskSummary(tasks, exportJobs, subtitleJobs)
    val extraItems = remember(exportJobs, subtitleJobs) { mapExtraUnifiedTasks(exportJobs, subtitleJobs) }
    val hasExtras = extraItems.isNotEmpty()
    var filter by remember { mutableStateOf<ConversionUiState?>(null) }
    var kindFilter by remember { mutableStateOf<UnifiedTaskKind?>(null) }
    val visible = if (kindFilter == null || kindFilter == UnifiedTaskKind.CONVERT) {
        tasks.filter { filter == null || conversionUiState(it) == filter }
    } else emptyList()
    val visibleExtras = extraItems.filter { item ->
        (kindFilter == null || item.kind == kindFilter) && (filter == null || item.state == filter)
    }
    val hasClearableExtras = exportJobs.any { it.phase != ExportPhase.RUNNING }
    val listState = rememberLazyListState()
    Column(modifier.fillMaxSize()) {
        DesktopTopBar(
            title = "转码队列",
            subtitle = if (hasExtras) {
                "共 ${unifiedSummary.total} 项 · 活跃 ${unifiedSummary.active}（转码 ${unifiedSummary.convertActive} · 导出 ${unifiedSummary.exportActive} · 字幕 ${unifiedSummary.subtitleActive}）"
            } else {
                "共 ${summary.total} 项 · 处理中 ${summary.running} · 排队中 ${summary.queued} · 已完成 ${summary.completed} · 失败 ${summary.failed} · 已取消 ${summary.cancelled}"
            },
            actions = {
                if (unifiedSummary.active > 0) {
                    DesktopGhostButton(onClick = onCancelAll, danger = true) { Text("全部取消", fontSize = 12.sp, lineHeight = 18.sp) }
                }
                if (canClearConversionHistory(tasks) || hasClearableExtras) {
                    DesktopGhostButton(onClick = onClearHistory) { Text("清空已结束", fontSize = 12.sp, lineHeight = 18.sp) }
                }
            },
        )
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .appleCardSurface(AppDimens.RadiusCard)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (hasExtras) {
                    DesktopSegmentedControl(
                        options = listOf(null) + UnifiedTaskKind.entries,
                        selected = kindFilter,
                        labelFor = { k -> k?.label ?: "全部类型" },
                        onSelect = { kindFilter = it },
                        slotWidth = 76.dp,
                    )
                }
                DesktopDropdown(
                    options = listOf(null) + ConversionUiState.entries.filter { it != ConversionUiState.Empty },
                    selected = filter,
                    labelFor = { state -> state?.let { conversionStatusModel(it).label } ?: "全部状态" },
                    onSelect = { filter = it }, modifier = Modifier.width(145.dp),
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("同时转换", fontSize = 12.sp, color = AppleColors.LabelSecondary)
                    DesktopDropdown(
                        options = (1..MonitorConfig.MAX_CONVERSION_CONCURRENT_LIMIT).toList() + 0,
                        selected = maxConcurrent,
                        labelFor = { if (it == 0) "无限制" else "$it 路" },
                        onSelect = onConcurrencyChange, modifier = Modifier.width(110.dp),
                    )
                }
            }
        }
        if (visible.isEmpty() && visibleExtras.isEmpty()) {
            DesktopStatePanel(
                DesktopContentState.Empty(Icons.Default.Autorenew,
                    if (tasks.isEmpty() && extraItems.isEmpty()) "当前没有后台任务" else "没有符合条件的任务",
                    if (tasks.isEmpty() && extraItems.isEmpty()) {
                        "打开一场录播的详情选择 MP4/MKV/弹幕压制，或在剪辑专区导出、触发语音字幕识别。"
                    } else {
                        "清除筛选条件以查看其它任务；已有任务不会被删除。"
                    }),
                modifier = Modifier.weight(1f).fillMaxWidth().appleCardSurface(AppDimens.RadiusCard),
                action = if (tasks.isEmpty() && extraItems.isEmpty()) null else ({
                    DesktopSecondaryButton(onClick = { filter = null; kindFilter = null }) { Text("清除筛选") }
                }),
            )
        } else {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .desktopSmoothWheelScroll(listState)
                        .padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(visibleExtras, key = { "${it.kind.name}:${it.id}" }) { item ->
                        UnifiedExtraTaskCard(
                            item = item,
                            onCancel = {
                                when (item.kind) {
                                    UnifiedTaskKind.EXPORT -> onCancelExport(item.id)
                                    UnifiedTaskKind.SUBTITLE -> onCancelSubtitle(item.id)
                                    UnifiedTaskKind.CONVERT -> Unit
                                }
                            },
                            onDismiss = {
                                if (item.kind == UnifiedTaskKind.EXPORT) onDismissExport(item.id)
                            },
                            onOpenFolder = { item.folder?.let(onOpenPath) },
                            onPlayOutput = { item.outputFile?.let(onPlayFile) },
                        )
                    }
                    items(visible, key = { it.id }) { task ->
                        ConversionTaskCard(task, { onCancel(task.id) }, { onRemove(task.id) },
                            { onRetry(task) }, { onOpenFolder(task) }, { onPlayOutput(task) })
                    }
                }
                AppVerticalScrollbar(listState = listState, modifier = Modifier.align(Alignment.CenterEnd))
            }
        }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnifiedExtraTaskCard(
    item: UnifiedTaskItem,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onOpenFolder: () -> Unit,
    onPlayOutput: () -> Unit,
) {
    Box(Modifier.fillMaxWidth().appleCardSurface(AppDimens.RadiusCard)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    item.kind.label,
                    color = AppleColors.Accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(AppDimens.RadiusPill)
                        .background(AppleColors.AccentSoft)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
                Text(
                    item.title,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                DesktopStatusBadge(conversionStatusModel(item.state))
                if (item.state == ConversionUiState.Completed && item.outputFile != null) {
                    DesktopTonalButton(onClick = onPlayOutput) { Text("播放产物", fontSize = 11.5.sp) }
                }
                if (item.folder != null) {
                    DesktopGhostButton(onClick = onOpenFolder) { Text("打开目录", fontSize = 11.5.sp) }
                }
                if (item.canCancel) {
                    DesktopGhostButton(onClick = onCancel, danger = true) { Text("取消任务", fontSize = 11.5.sp) }
                } else if (item.canDismiss) {
                    DesktopGhostButton(onClick = onDismiss) { Text("移除记录", fontSize = 11.5.sp) }
                }
            }
            if (item.state == ConversionUiState.Running || item.state == ConversionUiState.Queued) {
                val animated by animateFloatAsState(item.progress, animationSpec = AppMotion.ProgressSpring, label = "unified_progress")
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        listOfNotNull(
                            item.message?.takeIf { it.isNotBlank() } ?: "处理中…",
                            item.subtitle.takeIf { it.isNotBlank() },
                        ).joinToString(" · "),
                        fontSize = 11.5.sp,
                        color = AppleColors.LabelSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text("${(item.progress * 100).toInt()}%", style = TabularNumberStyle, fontSize = 11.5.sp, color = AppleColors.LabelPrimary)
                }
                val luminousBrush = Brush.horizontalGradient(listOf(AppleColors.Accent, Color(0xFF34D399)))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(AppDimens.RadiusCircle)
                        .background(AppleColors.SurfaceElevated.copy(alpha = 0.9f)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(animated)
                            .fillMaxHeight()
                            .clip(AppDimens.RadiusCircle)
                            .background(luminousBrush),
                    )
                }
            } else {
                val detail = listOfNotNull(item.subtitle.takeIf { it.isNotBlank() }, item.message?.takeIf { it.isNotBlank() }).joinToString(" · ")
                if (detail.isNotBlank()) {
                    Text(detail, fontSize = 11.5.sp, color = AppleColors.LabelSecondary, maxLines = 2)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConversionTaskCard(
    task: ConvertTask,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
    onRetry: () -> Unit,
    onOpenFolder: () -> Unit,
    onPlayOutput: () -> Unit,
) {
    val state = conversionUiState(task)
    Box(Modifier.fillMaxWidth().appleCardSurface(AppDimens.RadiusCard)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    task.mode.displayName,
                    color = AppleColors.LabelSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(AppDimens.RadiusPill)
                        .background(AppleColors.SurfaceElevated)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
                Text(
                    task.label,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                DesktopStatusBadge(conversionStatusModel(state))
                if (state == ConversionUiState.Completed && task.outputFile != null) {
                    DesktopTonalButton(onClick = onPlayOutput) { Text("播放产物", fontSize = 11.5.sp) }
                }
                DesktopGhostButton(onClick = onOpenFolder) { Text("打开目录", fontSize = 11.5.sp) }
                if (state == ConversionUiState.Failed) {
                    DesktopTonalButton(onClick = onRetry) { Text("重试", fontSize = 11.5.sp) }
                }
                if (state == ConversionUiState.Running || state == ConversionUiState.Queued) {
                    DesktopGhostButton(onClick = onCancel, danger = true) { Text("取消任务", fontSize = 11.5.sp) }
                } else {
                    AppTooltip("仅移除此任务的历史记录，不删除产物或录播") {
                        DesktopGhostButton(onClick = onRemove) { Text("移除记录", fontSize = 11.5.sp) }
                    }
                }
            }
            if (state == ConversionUiState.Running) {
                val progress = task.progress.coerceIn(0f, 1f)
                val animated by animateFloatAsState(progress, animationSpec = AppMotion.ProgressSpring, label = "convert_progress")
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        listOfNotNull(
                            task.message ?: "正在处理…",
                            burnOptionsSummary(task),
                            Format.formatTimestamp(task.startedAtMillis),
                        ).joinToString(" · "),
                        style = TabularNumberStyle,
                        fontSize = 11.5.sp,
                        color = AppleColors.LabelSecondary,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                    Text("${(progress * 100).toInt()}%", style = TabularNumberStyle, fontSize = 11.5.sp, color = AppleColors.LabelPrimary)
                }
                val luminousBrush = Brush.horizontalGradient(listOf(AppleColors.Accent, Color(0xFF34D399)))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(AppDimens.RadiusCircle)
                        .background(AppleColors.SurfaceElevated.copy(alpha = 0.9f)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(animated)
                            .fillMaxHeight()
                            .clip(AppDimens.RadiusCircle)
                            .background(luminousBrush),
                    )
                }
            } else {
                val detailText = when {
                    state == ConversionUiState.Completed && task.outputFile != null ->
                        "产物：${task.outputFile.absolutePath} (${Format.formatBytes(task.outputFile.length())}) · ${Format.formatTimestamp(task.startedAtMillis)}"
                    state == ConversionUiState.Failed ->
                        "失败原因：${task.message ?: "未知异常，请检查输入文件后重试。"}"
                    !task.message.isNullOrBlank() ->
                        "${task.message} · ${Format.formatTimestamp(task.startedAtMillis)}"
                    else ->
                        "所属目录：${task.sessionDir.absolutePath} · ${Format.formatTimestamp(task.startedAtMillis)}"
                }
                val burnSummary = burnOptionsSummary(task)
                Text(
                    listOfNotNull(detailText, burnSummary).joinToString(" · "),
                    style = TabularNumberStyle,
                    fontSize = 11.5.sp,
                    color = if (state == ConversionUiState.Failed) AppleColors.LabelPrimary else AppleColors.LabelSecondary,
                    maxLines = 2,
                )
            }
        }
    }
}

private fun burnOptionsSummary(task: ConvertTask): String? {
    if (task.mode != com.liverec.desktop.postprocess.ConvertMode.BURN_DANMAKU) return null
    val layers = buildList {
        if (task.burnOptions.includeNormal) add("滚动")
        if (task.burnOptions.includeGiftBanners) add("礼物横幅")
        if (task.burnOptions.includeSuperChat) add("SC")
    }
    return "图层：${layers.ifEmpty { listOf("无") }.joinToString(" + ")}"
}
