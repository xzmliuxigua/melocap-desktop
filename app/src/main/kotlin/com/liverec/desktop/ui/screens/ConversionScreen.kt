package com.liverec.desktop.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.text.selection.SelectionContainer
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
import com.liverec.desktop.postprocess.ConvertMode
import com.liverec.desktop.postprocess.ConvertTask
import com.liverec.desktop.postprocess.ConversionController
import com.liverec.desktop.translate.SubtitleService
import com.liverec.desktop.translate.SubtitleTaskState
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.NavItem
import com.liverec.desktop.ui.guide.GuideAnchorId
import com.liverec.desktop.ui.guide.guideAnchor
import com.liverec.desktop.ui.ShowcaseWorkspace
import com.liverec.desktop.ui.components.*
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.onNavRequested
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.TabularNumberStyle

@Composable
fun ConversionScreen(showcasePreview: Boolean = false) {
    val controllerTasks by ConversionController.tasks.collectAsState()
    var previewTasks by remember(showcasePreview) {
        mutableStateOf(
            if (showcasePreview) {
                val now = System.currentTimeMillis()
                val sessionDir = ShowcaseWorkspace.portraitSession()
                listOf(
                    ConvertTask(
                        id = "showcase-running",
                        sessionDir = sessionDir,
                        mode = ConvertMode.TRANSMUX,
                        label = "晚安星野 · 午后高能对局",
                        phase = ConvertPhase.RUNNING,
                        progress = 0.62f,
                        message = "正在封装第 2 / 3 个片段 · 预计剩余 00:18",
                        startedAtMillis = now - 42_000L,
                    ),
                    ConvertTask(
                        id = "showcase-queued",
                        sessionDir = ShowcaseWorkspace.landscapeSession(),
                        mode = ConvertMode.MKV_SUBTITLE,
                        label = "晚安星野 · 山海之间",
                        phase = ConvertPhase.QUEUED,
                        message = "等待并发空位",
                        startedAtMillis = now - 12_000L,
                    ),
                    ConvertTask(
                        id = "showcase-failed",
                        sessionDir = sessionDir,
                        mode = ConvertMode.BURN_DANMAKU,
                        label = "林间小鹿鹿 · 深夜电台",
                        phase = ConvertPhase.FAILED,
                        message = "示例状态：GPU 编码器繁忙，可切换软件编码重试",
                        startedAtMillis = now - 5_400_000L,
                    ),
                    ConvertTask(
                        id = "showcase-completed",
                        sessionDir = ShowcaseWorkspace.landscapeSession(),
                        mode = ConvertMode.TRANSMUX,
                        label = "晚安星野 · 周末旅行手记",
                        phase = ConvertPhase.COMPLETED,
                        progress = 1f,
                        message = "示例任务已完成",
                        startedAtMillis = now - 86_000L,
                        outputFile = ShowcaseWorkspace.completedConvertOutput(),
                    ),
                )
            } else emptyList(),
        )
    }
    val tasks = if (showcasePreview) previewTasks else controllerTasks
    val exportJobs by EditingExportController.jobs.collectAsState()
    val subtitleJobs by SubtitleService.jobs.collectAsState()
    val uploadTasks by com.liverec.desktop.upload.BilibiliUploadController.tasks.collectAsState()
    val config by MonitorHost.config.collectAsState()
    ConversionWorkbench(
        tasks = tasks,
        maxConcurrent = config.maxConcurrentConversions,
        onConcurrencyChange = { n -> MonitorHost.store.updateConfig { it.copy(maxConcurrentConversions = n) } },
        onCancelAll = {
            if (showcasePreview) {
                previewTasks = previewTasks.map { task ->
                    if (task.phase == ConvertPhase.RUNNING || task.phase == ConvertPhase.QUEUED) task.copy(phase = ConvertPhase.CANCELLED, message = "已在预览中取消") else task
                }
            } else {
                ConversionController.cancelAll()
                exportJobs.filter { it.phase == ExportPhase.RUNNING }.forEach { EditingExportController.cancel(it.id) }
                subtitleJobs.filterValues { it.busy }.keys.forEach { SubtitleService.cancelKey(it) }
                com.liverec.desktop.upload.BilibiliUploadController.cancelAll()
            }
        },
        onClearHistory = {
            if (showcasePreview) {
                previewTasks = previewTasks.filterNot { it.phase in setOf(ConvertPhase.COMPLETED, ConvertPhase.FAILED, ConvertPhase.CANCELLED) }
            } else {
                ConversionController.clearFinished()
                exportJobs.filter { it.phase != ExportPhase.RUNNING }.forEach { EditingExportController.dismiss(it.id) }
                com.liverec.desktop.upload.BilibiliUploadController.clearFinished()
            }
        },
        onRemove = { id ->
            if (showcasePreview) previewTasks = previewTasks.filterNot { it.id == id } else ConversionController.remove(id)
        },
        onCancel = { id ->
            if (showcasePreview) {
                previewTasks = previewTasks.map { task -> if (task.id == id) task.copy(phase = ConvertPhase.CANCELLED, message = "已在预览中取消") else task }
            } else ConversionController.cancel(id)
        },
        onRetry = { task ->
            if (showcasePreview) {
                previewTasks = previewTasks.map { item ->
                    if (item.id == task.id) item.copy(phase = ConvertPhase.RUNNING, progress = 0.08f, message = "预览重试中 · 不会启动实际转码") else item
                }
            } else ConversionController.retry(task.id)
        },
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
        uploadTasks = uploadTasks,
        onCancelExport = EditingExportController::cancel,
        onDismissExport = EditingExportController::dismiss,
        onCancelSubtitle = SubtitleService::cancelKey,
        onCancelUpload = com.liverec.desktop.upload.BilibiliUploadController::cancel,
        onDismissUpload = com.liverec.desktop.upload.BilibiliUploadController::remove,
        onRetryUpload = { com.liverec.desktop.upload.BilibiliUploadController.retry(it) },
        onOpenUrl = DesktopUtils::openUrl,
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

private enum class QueueSection(val title: String) {
    ACTIVE("进行中"), FAILED("需要处理"), HISTORY("历史记录"),
}

private val ConversionUiState.section: QueueSection
    get() = when (this) {
        ConversionUiState.Running, ConversionUiState.Queued -> QueueSection.ACTIVE
        ConversionUiState.Failed -> QueueSection.FAILED
        else -> QueueSection.HISTORY
    }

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
    uploadTasks: List<com.liverec.desktop.upload.UploadTask> = emptyList(),
    onCancelExport: (String) -> Unit = {},
    onDismissExport: (String) -> Unit = {},
    onCancelSubtitle: (String) -> Unit = {},
    onCancelUpload: (String) -> Unit = {},
    onDismissUpload: (String) -> Unit = {},
    onRetryUpload: (String) -> Unit = {},
    onOpenUrl: (String) -> Unit = {},
    onOpenPath: (java.io.File) -> Unit = {},
    onPlayFile: (java.io.File) -> Unit = {},
) {
    val language = LocalAppLanguage.current
    val summary = conversionSummary(tasks)
    val unifiedSummary = unifiedTaskSummary(tasks, exportJobs, subtitleJobs, uploadTasks)
    val extraItems = remember(exportJobs, subtitleJobs, uploadTasks, language) {
        mapExtraUnifiedTasks(exportJobs, subtitleJobs, language, uploadTasks)
    }
    val hasExtras = extraItems.isNotEmpty()
    var filter by remember { mutableStateOf<ConversionUiState?>(null) }
    var kindFilter by remember { mutableStateOf<UnifiedTaskKind?>(null) }
    var confirmingCancel by remember { mutableStateOf(false) }
    val visible = if (!hasExtras || kindFilter == null || kindFilter == UnifiedTaskKind.CONVERT) {
        tasks.filter { filter == null || conversionUiState(it) == filter }
    } else emptyList()
    val visibleExtras = extraItems.filter { item ->
        (kindFilter == null || item.kind == kindFilter) && (filter == null || item.state == filter)
    }
    val hasClearableExtras = exportJobs.any { it.phase != ExportPhase.RUNNING } ||
        uploadTasks.any {
            it.phase != com.liverec.desktop.upload.UploadPhase.QUEUED &&
                it.phase != com.liverec.desktop.upload.UploadPhase.UPLOADING
        }
    val listState = rememberLazyListState()
    val conversionsBySection = visible.groupBy { conversionUiState(it).section }
    val extrasBySection = visibleExtras.groupBy { it.state.section }
    LaunchedEffect(hasExtras) { if (!hasExtras) kindFilter = null }
    LaunchedEffect(filter, kindFilter) { listState.scrollToItem(0) }
    LaunchedEffect(unifiedSummary.active) { if (unifiedSummary.active == 0) confirmingCancel = false }
    if (confirmingCancel) {
        DesktopConfirmDialog(
            title = tr("取消全部 {0} 项后台任务？", unifiedSummary.active),
            message = tr(
                "将停止正在处理和排队的任务，包括当前筛选未显示的任务。\n转码 {0} 项，剪辑导出 {1} 项，语音字幕 {2} 项，B站投稿 {3} 项。",
                unifiedSummary.convertActive,
                unifiedSummary.exportActive,
                unifiedSummary.subtitleActive,
                unifiedSummary.uploadActive,
            ),
            confirmText = tr("确认全部取消"),
            dismissText = tr("继续处理"),
            danger = true,
            confirmEnabled = unifiedSummary.active > 0,
            onDismissRequest = { confirmingCancel = false },
            onConfirm = { confirmingCancel = false; onCancelAll() },
        )
    }
    Column(modifier.fillMaxSize()) {
        DesktopTopBar(
            modifier = Modifier.guideAnchor(GuideAnchorId.CONVERSION_TOP_BAR),
            title = tr("转码队列"),
            subtitle = if (hasExtras) {
                tr(
                    "共 {0} 项 · 活跃 {1}（转码 {2} · 导出 {3} · 字幕 {4} · 投稿 {5}）",
                    unifiedSummary.total,
                    unifiedSummary.active,
                    unifiedSummary.convertActive,
                    unifiedSummary.exportActive,
                    unifiedSummary.subtitleActive,
                    unifiedSummary.uploadActive,
                )
            } else {
                tr(
                    "共 {0} 项 · 处理中 {1} · 排队中 {2} · 已完成 {3} · 失败 {4} · 已取消 {5}",
                    summary.total,
                    summary.running,
                    summary.queued,
                    summary.completed,
                    summary.failed,
                    summary.cancelled,
                )
            },
            actions = {
                if (unifiedSummary.active > 0) {
                    DesktopGhostButton(onClick = { confirmingCancel = true }, danger = true, hoverWash = true) {
                        Text(tr("全部取消"))
                    }
                }
                if (canClearConversionHistory(tasks) || hasClearableExtras) {
                    AppTooltip(tr("清空所有已结束的转码和导出记录，包括筛选外的记录。保留文件和字幕记录。")) {
                        DesktopGhostButton(onClick = onClearHistory, hoverWash = true) { Text(tr("清空已结束")) }
                    }
                }
            },
        )
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().guideAnchor(GuideAnchorId.CONVERSION_FILTER_CONCURRENCY_BAR),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (hasExtras) {
                    DesktopSegmentedControl(
                        options = listOf(null) + UnifiedTaskKind.entries,
                        selected = kindFilter,
                        labelFor = { k -> k?.localizedLabel(language) ?: I18nCatalog.tr(language, "全部类型") },
                        onSelect = { kindFilter = it },
                        slotWidth = 88.dp,
                    )
                }
                DesktopDropdown(
                    options = listOf(null) + ConversionUiState.entries.filter { it != ConversionUiState.Empty },
                    selected = filter,
                    labelFor = { state -> state?.let { conversionStatusModel(it, language).label } ?: I18nCatalog.tr(language, "全部状态") },
                    onSelect = { filter = it }, modifier = Modifier.width(142.dp),
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("转码并发"), fontSize = 12.sp, color = AppleColors.LabelSecondary)
                    DesktopDropdown(
                        options = (1..MonitorConfig.MAX_CONVERSION_CONCURRENT_LIMIT).toList() + 0,
                        selected = maxConcurrent,
                        labelFor = { if (it == 0) I18nCatalog.tr(language, "无限制") else I18nCatalog.format(language, "{0} 路", it) },
                        onSelect = onConcurrencyChange, modifier = Modifier.width(120.dp),
                    )
                }
            }
        if (visible.isEmpty() && visibleExtras.isEmpty()) {
            DesktopStatePanel(
                DesktopContentState.Empty(Icons.Default.Autorenew,
                    if (tasks.isEmpty() && extraItems.isEmpty()) tr("当前没有后台任务") else tr("没有符合条件的任务"),
                    if (tasks.isEmpty() && extraItems.isEmpty()) {
                        tr("在录播详情里转封装或生成字幕，或从剪辑专区导出作品。")
                    } else {
                        tr("清除筛选条件以查看其它任务；已有任务不会被删除。")
                    }),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .guideAnchor(GuideAnchorId.CONVERSION_CONTENT_AREA)
                    .appleCardSurface(AppDimens.RadiusCard),
                action = if (tasks.isEmpty() && extraItems.isEmpty()) ({
                    DesktopSecondaryButton(onClick = { onNavRequested?.invoke(NavItem.LIBRARY) }) { Text(tr("打开录播媒体库")) }
                }) else ({
                    DesktopSecondaryButton(onClick = { filter = null; kindFilter = null }) { Text(tr("清除筛选")) }
                }),
            )
        } else {
            Box(Modifier.weight(1f).fillMaxWidth().guideAnchor(GuideAnchorId.CONVERSION_CONTENT_AREA)) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .desktopSmoothWheelScroll(listState)
                        .padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    for (section in QueueSection.entries) {
                        val conversions = conversionsBySection[section].orEmpty()
                        val extras = extrasBySection[section].orEmpty()
                        val count = conversions.size + extras.size
                        if (count == 0) continue
                        item(key = "section:${section.name}") {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(tr(section.title), style = MaterialTheme.typography.titleMedium,
                                    color = if (section == QueueSection.FAILED) AppleColors.DangerText else AppleColors.LabelPrimary)
                                Text(count.toString(), style = TabularNumberStyle, fontSize = 13.sp, color = AppleColors.LabelSecondary)
                                HorizontalDivider(Modifier.weight(1f), color = AppleColors.HairlineBorder)
                            }
                        }
                        items(conversions, key = { "convert:${it.id}" }) { task ->
                            ConversionTaskCard(task, { onCancel(task.id) }, { onRemove(task.id) },
                                { onRetry(task) }, { onOpenFolder(task) }, { onPlayOutput(task) })
                        }
                        items(extras, key = { "${it.kind.name}:${it.id}" }) { item ->
                            UnifiedExtraTaskCard(
                                item = item,
                                onCancel = {
                                    when (item.kind) {
                                        UnifiedTaskKind.EXPORT -> onCancelExport(item.id)
                                        UnifiedTaskKind.SUBTITLE -> onCancelSubtitle(item.id)
                                        UnifiedTaskKind.UPLOAD -> onCancelUpload(item.id)
                                        UnifiedTaskKind.CONVERT -> Unit
                                    }
                                },
                                onDismiss = {
                                    when (item.kind) {
                                        UnifiedTaskKind.EXPORT -> onDismissExport(item.id)
                                        UnifiedTaskKind.UPLOAD -> onDismissUpload(item.id)
                                        else -> Unit
                                    }
                                },
                                onRetry = {
                                    if (item.kind == UnifiedTaskKind.UPLOAD) onRetryUpload(item.id)
                                },
                                onOpenUrl = { item.externalUrl?.let(onOpenUrl) },
                                onOpenFolder = { item.folder?.let(onOpenPath) },
                                onPlayOutput = { item.outputFile?.let(onPlayFile) },
                            )
                        }
                    }
                }
                AppVerticalScrollbar(listState = listState, modifier = Modifier.align(Alignment.CenterEnd))
            }
        }
        }
    }
}

@Composable
private fun TaskProgress(progress: Float, message: String) {
    val fraction = progress.coerceIn(0f, 1f)
    val animated = animateFloatAsState(fraction, animationSpec = AppMotion.ProgressSpring, label = "task_progress")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AppTooltip(message, modifier = Modifier.weight(1f)) {
            Text(message, style = TabularNumberStyle, fontSize = 12.sp, color = AppleColors.LabelSecondary,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text("${(fraction * 100).toInt()}%", style = TabularNumberStyle, fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold, color = AppleColors.Accent)
    }
    LinearProgressIndicator(
        progress = { animated.value.coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth().height(5.dp).clip(AppDimens.RadiusCircle),
        color = AppleColors.Accent,
        trackColor = AppleColors.SurfaceElevated,
    )
}

@Composable
private fun TaskDetail(text: String, failed: Boolean) {
    if (text.isBlank()) return
    SelectionContainer {
        Text(text, style = TabularNumberStyle, fontSize = 12.sp, lineHeight = 18.sp,
            color = if (failed) AppleColors.DangerText else AppleColors.LabelSecondary,
            maxLines = if (failed) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun UnifiedExtraTaskCard(
    item: UnifiedTaskItem,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onRetry: () -> Unit = {},
    onOpenUrl: () -> Unit = {},
    onOpenFolder: () -> Unit,
    onPlayOutput: () -> Unit,
) {
    val language = LocalAppLanguage.current
    val taskAccent = when (item.state) {
        ConversionUiState.Running -> AppleColors.Accent
        ConversionUiState.Completed -> com.liverec.desktop.ui.theme.StatusColors.Live
        ConversionUiState.Failed -> AppleColors.SystemRed
        ConversionUiState.Queued -> com.liverec.desktop.ui.theme.StatusColors.Queued
        else -> AppleColors.SystemBlue
    }
    val taskTextInk = when (item.state) {
        ConversionUiState.Running -> AppleColors.Accent
        ConversionUiState.Completed -> AppleColors.SuccessText
        ConversionUiState.Failed -> AppleColors.DangerText
        ConversionUiState.Queued -> AppleColors.WarningText
        else -> AppleColors.InfoText
    }
    Box(
        Modifier
            .fillMaxWidth()
            .luminous3dCard(
                shape = AppDimens.RadiusCard,
                accentColor = taskAccent,
                maxTiltX = 0f,
                maxTiltY = 0f,
                liftDp = 1.dp,
                scaleBoost = 0f,
                idleBreathEnabled = false,
            ),
    ) {
        Column(Modifier.padding(horizontal = 15.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    item.kind.localizedLabel(language),
                    color = taskTextInk,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(AppDimens.RadiusPill)
                        .background(taskAccent.copy(alpha = 0.12f))
                        .border(0.6.dp, taskAccent.copy(alpha = 0.28f), AppDimens.RadiusPill)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
                Text(
                    item.title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                DesktopStatusBadge(conversionStatusModel(item.state, language))
                if (item.state == ConversionUiState.Completed && !item.externalUrl.isNullOrBlank()) {
                    DesktopTonalButton(onClick = onOpenUrl) { Text(tr("打开视频页"), fontSize = 12.sp) }
                }
                if (item.state == ConversionUiState.Completed && item.outputFile != null) {
                    DesktopTonalButton(onClick = onPlayOutput) { Text(tr("播放产物"), fontSize = 12.sp) }
                }
                if (item.canRetry) {
                    DesktopTonalButton(onClick = onRetry) { Text(tr("重试"), fontSize = 12.sp) }
                }
                if (item.folder != null) {
                    DesktopGhostButton(onClick = onOpenFolder) { Text(tr("打开目录"), fontSize = 12.sp) }
                }
                if (item.canCancel) {
                    DesktopGhostButton(onClick = onCancel, danger = true) { Text(tr("取消任务"), fontSize = 12.sp) }
                } else if (item.canDismiss) {
                    DesktopGhostButton(onClick = onDismiss) { Text(tr("移除记录"), fontSize = 12.sp) }
                }
            }
            val detail = listOfNotNull(item.message?.takeIf { it.isNotBlank() }, item.subtitle.takeIf { it.isNotBlank() }).joinToString(" · ")
            if (item.state == ConversionUiState.Running) {
                TaskProgress(item.progress, detail)
            } else {
                TaskDetail(detail, item.state == ConversionUiState.Failed)
            }
        }
    }
}

@Composable
private fun ConversionTaskCard(
    task: ConvertTask,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
    onRetry: () -> Unit,
    onOpenFolder: () -> Unit,
    onPlayOutput: () -> Unit,
) {
    val language = LocalAppLanguage.current
    val state = conversionUiState(task)
    val taskAccent = when (state) {
        ConversionUiState.Running -> AppleColors.Accent
        ConversionUiState.Completed -> com.liverec.desktop.ui.theme.StatusColors.Live
        ConversionUiState.Failed -> AppleColors.SystemRed
        ConversionUiState.Queued -> com.liverec.desktop.ui.theme.StatusColors.Queued
        else -> AppleColors.SystemBlue
    }
    val taskTextInk = when (state) {
        ConversionUiState.Running -> AppleColors.Accent
        ConversionUiState.Completed -> AppleColors.SuccessText
        ConversionUiState.Failed -> AppleColors.DangerText
        ConversionUiState.Queued -> AppleColors.WarningText
        else -> AppleColors.InfoText
    }
    Box(
        Modifier
            .fillMaxWidth()
            .luminous3dCard(
                shape = AppDimens.RadiusCard,
                accentColor = taskAccent,
                maxTiltX = 0f,
                maxTiltY = 0f,
                liftDp = 1.dp,
                scaleBoost = 0f,
                idleBreathEnabled = false,
            ),
    ) {
        Column(Modifier.padding(horizontal = 15.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    task.mode.localizedDisplayName(language),
                    color = taskTextInk,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(AppDimens.RadiusPill)
                        .background(taskAccent.copy(alpha = 0.12f))
                        .border(0.6.dp, taskAccent.copy(alpha = 0.28f), AppDimens.RadiusPill)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
                Text(
                    task.label,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppleColors.LabelPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                DesktopStatusBadge(conversionStatusModel(state, language))
                if (state == ConversionUiState.Completed && task.outputFile != null) {
                    DesktopTonalButton(onClick = onPlayOutput) { Text(tr("播放产物"), fontSize = 12.sp) }
                }
                DesktopGhostButton(onClick = onOpenFolder) { Text(tr("打开目录"), fontSize = 12.sp) }
                if (state == ConversionUiState.Failed) {
                    DesktopTonalButton(onClick = onRetry) { Text(tr("重试"), fontSize = 12.sp) }
                }
                if (state == ConversionUiState.Running || state == ConversionUiState.Queued) {
                    DesktopGhostButton(onClick = onCancel, danger = true) { Text(tr("取消任务"), fontSize = 12.sp) }
                } else {
                    AppTooltip(tr("仅移除此任务的历史记录，不删除产物或录播")) {
                        DesktopGhostButton(onClick = onRemove) { Text(tr("移除记录"), fontSize = 12.sp) }
                    }
                }
            }
            if (state == ConversionUiState.Running) {
                TaskProgress(task.progress, listOfNotNull(
                    task.message ?: tr("正在处理…"), burnOptionsSummary(task, language), Format.formatTimestamp(task.startedAtMillis),
                ).joinToString(" · "))
            } else {
                val detailText = when {
                    state == ConversionUiState.Completed && task.outputFile != null ->
                        tr(
                            "产物：{0} ({1}) · {2}",
                            task.outputFile.absolutePath,
                            Format.formatBytes(task.outputFile.length()),
                            Format.formatTimestamp(task.startedAtMillis),
                        )
                    state == ConversionUiState.Failed ->
                        tr("失败原因：{0}", task.message ?: tr("未知异常，请检查输入文件后重试。"))
                    !task.message.isNullOrBlank() ->
                        "${task.message} · ${Format.formatTimestamp(task.startedAtMillis)}"
                    else ->
                        tr("所属目录：{0} · {1}", task.sessionDir.absolutePath, Format.formatTimestamp(task.startedAtMillis))
                }
                val burnSummary = burnOptionsSummary(task, language)
                TaskDetail(listOfNotNull(detailText, burnSummary).joinToString(" · "), state == ConversionUiState.Failed)
            }
        }
    }
}

private fun burnOptionsSummary(task: ConvertTask, language: AppLanguage = AppLanguage.ZH_CN): String? {
    if (task.mode != com.liverec.desktop.postprocess.ConvertMode.BURN_DANMAKU) return null
    val effectiveMode = task.burnOptions.displayMode
        ?: task.styleSnapshot?.displayMode
        ?: com.liverec.desktop.data.DanmakuDisplayMode.SCROLLING
    val isChatStream = effectiveMode == com.liverec.desktop.data.DanmakuDisplayMode.CHAT_STREAM
    val modeLabel = if (isChatStream) {
        I18nCatalog.tr(language, "右侧聊天流")
    } else {
        I18nCatalog.tr(language, "传统滚动")
    }
    val layers = buildList {
        if (task.burnOptions.includeNormal) {
            add(I18nCatalog.tr(language, if (isChatStream) "聊天消息" else "滚动"))
        }
        if (task.burnOptions.includeGiftBanners) {
            add(I18nCatalog.tr(language, if (isChatStream) "礼物与舰长" else "礼物横幅"))
        }
        if (task.burnOptions.includeSuperChat) add("SC")
    }
    return I18nCatalog.format(
        language,
        "模式：{0} · 图层：{1}",
        modeLabel,
        layers.ifEmpty { listOf(I18nCatalog.tr(language, "无")) }.joinToString(" + "),
    )
}
