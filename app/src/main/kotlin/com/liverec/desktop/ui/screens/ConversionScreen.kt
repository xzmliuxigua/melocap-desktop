package com.liverec.desktop.ui.screens

import androidx.compose.animation.animateContentSize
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.postprocess.ConvertMode
import com.liverec.desktop.postprocess.ConvertPhase
import com.liverec.desktop.postprocess.ConvertTask
import com.liverec.desktop.postprocess.ConversionController
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.components.AppTooltip
import com.liverec.desktop.ui.components.AppVerticalScrollbar
import com.liverec.desktop.ui.components.DesktopEmptyState
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.components.PulsingDot
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.TabularNumberStyle

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ConversionScreen() {
    val tasks by ConversionController.tasks.collectAsState()

    val runningCount = tasks.count { it.phase == ConvertPhase.RUNNING }
    val queuedCount = tasks.count { it.phase == ConvertPhase.QUEUED }
    val completedCount = tasks.count { it.phase == ConvertPhase.COMPLETED }
    val failedCount = tasks.count { it.phase == ConvertPhase.FAILED }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 顶部操作栏
        com.liverec.desktop.ui.components.StudioBreadcrumb("转码队列")
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column {
                Text(
                    text = "转换队列",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppleColors.LabelPrimary,
                    letterSpacing = (-0.3).sp,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "处理中 $runningCount",
                        fontSize = 13.sp,
                        color = if (runningCount > 0) AppleColors.SystemGreen else AppleColors.LabelSecondary,
                        fontWeight = if (runningCount > 0) FontWeight.Bold else FontWeight.Normal,
                        style = TabularNumberStyle,
                    )
                    Text(text = "•", color = AppleColors.LabelTertiary)
                    Text(
                        text = "排队中 $queuedCount",
                        fontSize = 13.sp,
                        color = AppleColors.LabelSecondary,
                        style = TabularNumberStyle,
                    )
                    Text(text = "•", color = AppleColors.LabelTertiary)
                    Text(
                        text = "已完成 $completedCount",
                        fontSize = 13.sp,
                        color = AppleColors.SystemGreen,
                        style = TabularNumberStyle,
                    )
                    if (failedCount > 0) {
                        Text(text = "•", color = AppleColors.LabelTertiary)
                        Text(
                            text = "失败 $failedCount",
                            fontSize = 13.sp,
                            color = AppleColors.SystemRed,
                            fontWeight = FontWeight.Bold,
                            style = TabularNumberStyle,
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (runningCount > 0 || queuedCount > 0) {
                    DesktopSecondaryButton(
                        onClick = { ConversionController.cancelAll() },
                        danger = true,
                        modifier = Modifier.height(34.dp),
                    ) {
                        Icon(imageVector = Icons.Default.Cancel, contentDescription = null, modifier = Modifier.size(15.dp), tint = AppleColors.SystemRed)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("全部取消", fontSize = 12.sp, color = AppleColors.SystemRed)
                    }
                }

                if (completedCount > 0 || failedCount > 0) {
                    DesktopSecondaryButton(
                        onClick = { ConversionController.clearFinished() },
                        modifier = Modifier.height(34.dp),
                    ) {
                        Icon(imageVector = Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(15.dp), tint = AppleColors.LabelPrimary)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("清空已结束", fontSize = 12.sp, color = AppleColors.LabelPrimary)
                    }
                }
            }
        }

        val config by com.liverec.desktop.monitor.MonitorHost.config.collectAsState()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Text("任务状态", fontSize = 12.sp, color = AppleColors.LabelSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("同时转换", fontSize = 12.sp, color = AppleColors.LabelSecondary)
                com.liverec.desktop.ui.components.DesktopDropdown(
                    options = (1..com.liverec.desktop.data.MonitorConfig.MAX_CONVERSION_CONCURRENT_LIMIT).toList() + 0,
                    selected = config.maxConcurrentConversions,
                    labelFor = { if (it == 0) "无限制" else "$it 路" },
                    onSelect = { n -> com.liverec.desktop.monitor.MonitorHost.store.updateConfig { it.copy(maxConcurrentConversions = n) } },
                    modifier = Modifier.width(120.dp),
                )
            }
        }

        // 任务列表
        if (tasks.isEmpty()) {
            DesktopEmptyState(
                icon = Icons.Default.Autorenew,
                title = "当前没有转码任务",
                subtitle = "打开一场录播的详情，选择 MP4 转封装、MKV 软字幕或弹幕硬压制。",
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        } else {
            val listState = rememberLazyListState()
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(tasks, key = { it.id }) { task ->
                        MacTaskCard(
                            modifier = Modifier.animateItem(placementSpec = AppMotion.PlacementSpring),
                            task = task,
                            onCancel = { ConversionController.cancel(task.id) },
                            onRemove = { ConversionController.remove(task.id) },
                            onRetry = {
                                ConversionController.remove(task.id)
                                ConversionController.enqueue(task.sessionDir, task.mode)
                            },
                            onOpenFolder = { DesktopUtils.openDirectory(task.sessionDir) },
                            onPlayOutput = {
                                task.outputFile?.let { DesktopUtils.openFile(it) }
                            },
                        )
                    }
                }
                AppVerticalScrollbar(
                    listState = listState,
                    modifier = Modifier.align(Alignment.CenterEnd),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MacTaskCard(
    task: ConvertTask,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
    onRetry: () -> Unit,
    onOpenFolder: () -> Unit,
    onPlayOutput: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val phaseColor = when (task.phase) {
        ConvertPhase.RUNNING -> AppleColors.SystemGreen
        ConvertPhase.QUEUED -> AppleColors.SystemOrange
        ConvertPhase.COMPLETED -> AppleColors.SystemBlue
        ConvertPhase.FAILED -> AppleColors.SystemRed
        ConvertPhase.CANCELLED -> AppleColors.LabelTertiary
    }

    val phaseLabel = when (task.phase) {
        ConvertPhase.RUNNING -> "处理中"
        ConvertPhase.QUEUED -> "排队中"
        ConvertPhase.COMPLETED -> "已完成"
        ConvertPhase.FAILED -> "失败"
        ConvertPhase.CANCELLED -> "已取消"
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = AppMotion.ExpandSpring)
            .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard),
        shape = AppDimens.RadiusCard,
        colors = CardDefaults.cardColors(containerColor = AppleColors.CardBackground),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 头部
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(AppDimens.RadiusPill)
                            .background(AppleColors.SystemIndigo.copy(alpha = 0.15f))
                            .border(0.6.dp, AppleColors.SystemIndigo.copy(alpha = 0.35f), AppDimens.RadiusPill)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = task.mode.displayName,
                            color = AppleColors.SystemIndigo,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    Text(
                        text = task.label,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = AppleColors.LabelPrimary,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .clip(AppDimens.RadiusPill)
                        .background(phaseColor.copy(alpha = 0.12f))
                        .border(0.6.dp, phaseColor.copy(alpha = 0.3f), AppDimens.RadiusPill)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    if (task.phase == ConvertPhase.RUNNING) {
                        PulsingDot(color = phaseColor, size = 5.dp, pulsing = true)
                    }
                    Text(
                        text = phaseLabel,
                        color = phaseColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            // 目录与时间
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "所属目录：${task.sessionDir.name}",
                    fontSize = 12.sp,
                    color = AppleColors.LabelSecondary,
                )
                Text(
                    text = Format.formatTimestamp(task.startedAtMillis),
                    fontSize = 11.sp,
                    color = AppleColors.LabelTertiary,
                    style = TabularNumberStyle,
                )
            }

            // 进度条
            if (task.phase == ConvertPhase.RUNNING) {
                val animatedProgress by animateFloatAsState(
                    targetValue = task.progress.coerceIn(0f, 1f),
                    animationSpec = AppMotion.ProgressSpring,
                    label = "convert_progress",
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = task.message ?: "正在调用 FFmpeg 流水线加速处理中…",
                            fontSize = 11.sp,
                            color = AppleColors.LabelSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${(task.progress * 100).toInt()}%",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppleColors.SystemGreen,
                            style = TabularNumberStyle,
                        )
                    }
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(AppDimens.RadiusPill),
                        color = AppleColors.SystemGreen,
                        trackColor = AppleColors.SurfaceElevated,
                    )
                }
            } else if (task.phase == ConvertPhase.COMPLETED && task.outputFile != null) {
                Text(
                    text = "产物：${task.outputFile.name} (${Format.formatBytes(task.outputFile.length())})",
                    fontSize = 12.sp,
                    color = AppleColors.SystemGreen,
                    fontWeight = FontWeight.Medium,
                    style = TabularNumberStyle,
                )
            } else if (task.phase == ConvertPhase.FAILED) {
                Text(
                    text = "失败原因：${task.message ?: "未知异常"}",
                    fontSize = 12.sp,
                    color = AppleColors.SystemRed,
                )
            }

            HorizontalDivider(color = AppleColors.HairlineBorder, thickness = 0.8.dp)

            // 底部操作按钮
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                    if (task.phase == ConvertPhase.COMPLETED && task.outputFile != null) {
                        Button(
                            onClick = onPlayOutput,
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            shape = AppDimens.RadiusControl,
                            colors = ButtonDefaults.buttonColors(containerColor = AppleColors.SystemGreen),
                            modifier = Modifier.height(28.dp).pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(13.dp), tint = Color.White)
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("播放产物", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }

                    DesktopSecondaryButton(
                        onClick = onOpenFolder,
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier.height(28.dp),
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(13.dp), tint = AppleColors.LabelSecondary)
                        Spacer(modifier = Modifier.width(3.dp))
                        Text("打开目录", fontSize = 11.sp, color = AppleColors.LabelPrimary)
                    }

                    if (task.phase == ConvertPhase.FAILED) {
                        DesktopSecondaryButton(
                            onClick = onRetry,
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier.height(28.dp),
                        ) {
                            Icon(Icons.Default.Replay, contentDescription = null, modifier = Modifier.size(13.dp), tint = AppleColors.LabelSecondary)
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("重试", fontSize = 11.sp, color = AppleColors.LabelPrimary)
                        }
                    }

                    if (task.phase == ConvertPhase.RUNNING || task.phase == ConvertPhase.QUEUED) {
                        DesktopSecondaryButton(
                            onClick = onCancel,
                            danger = true,
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier.height(28.dp),
                        ) {
                            Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(13.dp), tint = AppleColors.SystemRed)
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("取消", fontSize = 11.sp, color = AppleColors.SystemRed)
                        }
                    } else {
                        AppTooltip(text = "移除记录") {
                            IconButton(
                                onClick = onRemove,
                                modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "移除", tint = AppleColors.LabelSecondary, modifier = Modifier.size(15.dp))
                            }
                        }
                    }
            }
        }
    }
}
