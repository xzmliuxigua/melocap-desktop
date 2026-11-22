package com.liverec.desktop.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import com.liverec.desktop.postprocess.ConvertPhase
import com.liverec.desktop.postprocess.ConvertTask
import com.liverec.desktop.ui.components.DesktopStatusModel
import com.liverec.desktop.ui.components.DesktopStatusTone

enum class ConversionUiState { Empty, Queued, Running, Completed, Failed, Cancelled }

data class ConversionSummary(
    val total: Int,
    val queued: Int,
    val running: Int,
    val completed: Int,
    val failed: Int,
    val cancelled: Int,
)

fun conversionUiState(task: ConvertTask?): ConversionUiState = when (task?.phase) {
    null -> ConversionUiState.Empty
    ConvertPhase.QUEUED -> ConversionUiState.Queued
    ConvertPhase.RUNNING -> ConversionUiState.Running
    ConvertPhase.COMPLETED -> ConversionUiState.Completed
    ConvertPhase.FAILED -> ConversionUiState.Failed
    ConvertPhase.CANCELLED -> ConversionUiState.Cancelled
}

fun conversionSummary(tasks: List<ConvertTask>): ConversionSummary = ConversionSummary(
    tasks.size,
    tasks.count { it.phase == ConvertPhase.QUEUED },
    tasks.count { it.phase == ConvertPhase.RUNNING },
    tasks.count { it.phase == ConvertPhase.COMPLETED },
    tasks.count { it.phase == ConvertPhase.FAILED },
    tasks.count { it.phase == ConvertPhase.CANCELLED },
)

fun canClearConversionHistory(tasks: List<ConvertTask>): Boolean = tasks.any {
    it.phase == ConvertPhase.COMPLETED || it.phase == ConvertPhase.FAILED || it.phase == ConvertPhase.CANCELLED
}

internal fun conversionStatusModel(state: ConversionUiState): DesktopStatusModel = when (state) {
    ConversionUiState.Empty -> DesktopStatusModel("无任务", DesktopStatusTone.Neutral, Icons.Default.Inbox)
    ConversionUiState.Queued -> DesktopStatusModel("排队中", DesktopStatusTone.Warning, Icons.Default.Schedule)
    ConversionUiState.Running -> DesktopStatusModel("处理中", DesktopStatusTone.Info, Icons.Default.Autorenew)
    ConversionUiState.Completed -> DesktopStatusModel("已完成", DesktopStatusTone.Good, Icons.Default.CheckCircle)
    ConversionUiState.Failed -> DesktopStatusModel("失败", DesktopStatusTone.Critical, Icons.Default.Error)
    ConversionUiState.Cancelled -> DesktopStatusModel("已取消", DesktopStatusTone.Neutral, Icons.Default.Cancel)
}
