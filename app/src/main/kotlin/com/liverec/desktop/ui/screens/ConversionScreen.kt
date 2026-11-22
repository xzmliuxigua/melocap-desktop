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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.postprocess.ConvertPhase
import com.liverec.desktop.postprocess.ConvertTask
import com.liverec.desktop.postprocess.ConversionController
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.components.*
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.TabularNumberStyle

@Composable
fun ConversionScreen() {
    val tasks by ConversionController.tasks.collectAsState()
    val config by MonitorHost.config.collectAsState()
    ConversionWorkbench(
        tasks = tasks,
        maxConcurrent = config.maxConcurrentConversions,
        onConcurrencyChange = { n -> MonitorHost.store.updateConfig { it.copy(maxConcurrentConversions = n) } },
        onCancelAll = ConversionController::cancelAll,
        onClearHistory = ConversionController::clearFinished,
        onRemove = ConversionController::remove,
        onCancel = ConversionController::cancel,
        onRetry = { task ->
            ConversionController.remove(task.id)
            ConversionController.enqueue(task.sessionDir, task.mode, task.overrides)
        },
        onOpenFolder = { task -> DesktopUtils.openDirectory(task.sessionDir) },
        onPlayOutput = { task -> task.outputFile?.let { DesktopUtils.openFile(it) } },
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
) {
    val summary = conversionSummary(tasks)
    var filter by remember { mutableStateOf<ConversionUiState?>(null) }
    val visible = tasks.filter { filter == null || conversionUiState(it) == filter }
    val listState = rememberLazyListState()
    Column(modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        DesktopPageHeader(
            title = "转码队列",
            description = "仅显示转码任务；移除历史记录不会删除媒体文件。",
            breadcrumb = null,
            actions = {
                if (summary.running + summary.queued > 0) {
                    DesktopSecondaryButton(onClick = onCancelAll, danger = true) { Text("全部取消", fontSize = 12.sp, lineHeight = 18.sp) }
                }
                if (canClearConversionHistory(tasks)) {
                    DesktopSecondaryButton(onClick = onClearHistory) { Text("清空已结束", fontSize = 12.sp, lineHeight = 18.sp) }
                }
            },
        )
        Text("共 ${summary.total} 项 · 处理中 ${summary.running} · 排队中 ${summary.queued} · 已完成 ${summary.completed} · 失败 ${summary.failed} · 已取消 ${summary.cancelled}",
            style = TabularNumberStyle, fontSize = 12.sp, lineHeight = 19.sp, color = AppleColors.LabelSecondary)
        HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
        if (visible.isEmpty()) {
            DesktopStatePanel(
                DesktopContentState.Empty(Icons.Default.Autorenew,
                    if (tasks.isEmpty()) "当前没有转码任务" else "没有符合状态的任务",
                    if (tasks.isEmpty()) "打开一场录播的详情，选择 MP4 转封装、MKV 软字幕或弹幕硬压制。" else "清除状态筛选以查看其它任务；已有任务不会被删除。"),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                action = if (tasks.isEmpty()) null else ({ TextButton(onClick = { filter = null }) { Text("清除筛选") } }),
            )
        } else {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
    Card(Modifier.fillMaxWidth().border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
        shape = AppDimens.RadiusCard, colors = CardDefaults.cardColors(containerColor = AppleColors.CardBackground)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(task.mode.displayName, color = AppleColors.LabelSecondary, fontSize = 11.sp, lineHeight = 17.sp)
                    Text(task.label, fontSize = 14.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, color = AppleColors.LabelPrimary)
                }
                DesktopStatusBadge(conversionStatusModel(state))
            }
            Text("所属目录：${task.sessionDir.absolutePath}", fontSize = 12.sp, lineHeight = 18.sp, color = AppleColors.LabelSecondary)
            Text(Format.formatTimestamp(task.startedAtMillis), style = TabularNumberStyle,
                fontSize = 11.sp, lineHeight = 17.sp, color = AppleColors.LabelSecondary)
            if (state == ConversionUiState.Running) {
                val progress = task.progress.coerceIn(0f, 1f)
                val animated by animateFloatAsState(progress, animationSpec = AppMotion.ProgressSpring, label = "convert_progress")
                Text(task.message ?: "正在调用 FFmpeg 流水线处理中…", fontSize = 12.sp, lineHeight = 18.sp, color = AppleColors.LabelSecondary)
                Text("${(progress * 100).toInt()}%", style = TabularNumberStyle, fontSize = 12.sp, lineHeight = 18.sp, color = AppleColors.LabelPrimary)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(AppDimens.RadiusPill)
                        .background(AppleColors.SurfaceElevated),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(animated)
                            .fillMaxHeight()
                            .clip(AppDimens.RadiusPill)
                            .background(AppleColors.Accent),
                    )
                }
            } else if (state == ConversionUiState.Completed && task.outputFile != null) {
                Text("产物：${task.outputFile.absolutePath} (${Format.formatBytes(task.outputFile.length())})", style = TabularNumberStyle,
                    fontSize = 12.sp, lineHeight = 18.sp, color = AppleColors.LabelPrimary)
            } else if (state == ConversionUiState.Failed) {
                Text("失败原因：${task.message ?: "未知异常，请检查输入文件后重试。"}", fontSize = 12.sp, lineHeight = 18.sp, color = AppleColors.LabelPrimary)
            } else if (!task.message.isNullOrBlank()) {
                Text(task.message, fontSize = 12.sp, lineHeight = 18.sp, color = AppleColors.LabelSecondary)
            }
            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (state == ConversionUiState.Completed && task.outputFile != null) {
                    DesktopSecondaryButton(onClick = onPlayOutput) { Text("播放产物", fontSize = 12.sp, lineHeight = 18.sp) }
                }
                DesktopSecondaryButton(onClick = onOpenFolder) { Text("打开目录", fontSize = 12.sp, lineHeight = 18.sp) }
                if (state == ConversionUiState.Failed) {
                    DesktopSecondaryButton(onClick = onRetry) { Text("重试", fontSize = 12.sp, lineHeight = 18.sp) }
                }
                if (state == ConversionUiState.Running || state == ConversionUiState.Queued) {
                    DesktopSecondaryButton(onClick = onCancel, danger = true) { Text("取消任务", fontSize = 12.sp, lineHeight = 18.sp) }
                } else {
                    AppTooltip("仅移除此任务的历史记录，不删除产物或录播") {
                        DesktopSecondaryButton(onClick = onRemove) { Text("移除记录", fontSize = 12.sp, lineHeight = 18.sp) }
                    }
                }
            }
        }
    }
}
