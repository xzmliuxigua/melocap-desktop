package com.liverec.desktop.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import com.liverec.desktop.postprocess.ConvertMode
import com.liverec.desktop.postprocess.ConvertPhase
import com.liverec.desktop.postprocess.ConvertTask
import com.liverec.desktop.ui.components.DesktopStatusModel
import com.liverec.desktop.ui.components.DesktopStatusTone
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog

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

internal fun ConvertMode.localizedDisplayName(language: AppLanguage = AppLanguage.ZH_CN): String =
    when (this) {
        ConvertMode.TRANSMUX -> I18nCatalog.tr(language, "无损转封装 MP4")
        ConvertMode.MKV_SUBTITLE -> I18nCatalog.tr(language, "软字幕 MKV 封装")
        ConvertMode.BURN_DANMAKU -> I18nCatalog.tr(language, "硬件加速弹幕硬压制")
    }

internal fun conversionStatusModel(
    state: ConversionUiState,
    language: AppLanguage = AppLanguage.ZH_CN,
): DesktopStatusModel = when (state) {
    ConversionUiState.Empty -> DesktopStatusModel(I18nCatalog.tr(language, "无任务"), DesktopStatusTone.Neutral, Icons.Default.Inbox)
    ConversionUiState.Queued -> DesktopStatusModel(I18nCatalog.tr(language, "排队中"), DesktopStatusTone.Warning, Icons.Default.Schedule)
    ConversionUiState.Running -> DesktopStatusModel(I18nCatalog.tr(language, "处理中"), DesktopStatusTone.Info, Icons.Default.Autorenew)
    ConversionUiState.Completed -> DesktopStatusModel(I18nCatalog.tr(language, "已完成"), DesktopStatusTone.Good, Icons.Default.CheckCircle)
    ConversionUiState.Failed -> DesktopStatusModel(I18nCatalog.tr(language, "失败"), DesktopStatusTone.Critical, Icons.Default.Error)
    ConversionUiState.Cancelled -> DesktopStatusModel(I18nCatalog.tr(language, "已取消"), DesktopStatusTone.Neutral, Icons.Default.Cancel)
}
