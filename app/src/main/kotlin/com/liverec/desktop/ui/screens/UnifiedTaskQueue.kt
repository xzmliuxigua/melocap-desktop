package com.liverec.desktop.ui.screens

import com.liverec.desktop.editing.ExportJob
import com.liverec.desktop.editing.ExportPhase
import com.liverec.desktop.postprocess.ConvertPhase
import com.liverec.desktop.postprocess.ConvertTask
import com.liverec.desktop.translate.SubtitleTaskState
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.upload.UploadPhase
import com.liverec.desktop.upload.UploadTask
import java.io.File

enum class UnifiedTaskKind(val label: String) {
    CONVERT("转码"),
    EXPORT("剪辑导出"),
    SUBTITLE("语音字幕"),
    UPLOAD("B站投稿");

    fun localizedLabel(language: AppLanguage = AppLanguage.ZH_CN): String = when (this) {
        CONVERT -> I18nCatalog.tr(language, "转码")
        EXPORT -> I18nCatalog.tr(language, "剪辑导出")
        SUBTITLE -> I18nCatalog.tr(language, "语音字幕")
        UPLOAD -> I18nCatalog.tr(language, "B站投稿")
    }
}

data class UnifiedTaskItem(
    val id: String,
    val kind: UnifiedTaskKind,
    val title: String,
    val subtitle: String,
    val folder: File?,
    val outputFile: File?,
    val state: ConversionUiState,
    val progress: Float,
    val message: String?,
    val canCancel: Boolean,
    val canDismiss: Boolean,
    val canRetry: Boolean = false,
    val externalUrl: String? = null,
)

data class UnifiedTaskSummary(
    val total: Int,
    val active: Int,
    val convertActive: Int,
    val exportActive: Int,
    val subtitleActive: Int,
    val uploadActive: Int = 0,
)

fun activeBackgroundTaskCount(
    convertTasks: List<ConvertTask>,
    exportJobs: List<ExportJob>,
    subtitleJobs: Map<String, SubtitleTaskState>,
    uploadTasks: List<UploadTask> = emptyList(),
): Int = unifiedTaskSummary(convertTasks, exportJobs, subtitleJobs, uploadTasks).active

fun unifiedTaskSummary(
    convertTasks: List<ConvertTask>,
    exportJobs: List<ExportJob>,
    subtitleJobs: Map<String, SubtitleTaskState>,
    uploadTasks: List<UploadTask> = emptyList(),
): UnifiedTaskSummary {
    val convertActive = convertTasks.count { it.phase == ConvertPhase.QUEUED || it.phase == ConvertPhase.RUNNING }
    val exportActive = exportJobs.count { it.phase == ExportPhase.RUNNING }
    val subtitleActive = subtitleJobs.values.count { it.busy }
    val uploadActive = uploadTasks.count { it.phase == UploadPhase.QUEUED || it.phase == UploadPhase.UPLOADING }
    return UnifiedTaskSummary(
        total = convertTasks.size + exportJobs.size + subtitleJobs.size + uploadTasks.size,
        active = convertActive + exportActive + subtitleActive + uploadActive,
        convertActive = convertActive,
        exportActive = exportActive,
        subtitleActive = subtitleActive,
        uploadActive = uploadActive,
    )
}

internal fun mapSubtitleUiState(state: SubtitleTaskState): ConversionUiState = when {
    state.busy && state.phase == "排队中" -> ConversionUiState.Queued
    state.busy -> ConversionUiState.Running
    state.phase == "失败" || state.phase == "未完成" -> ConversionUiState.Failed
    state.phase == "已取消" -> ConversionUiState.Cancelled
    else -> ConversionUiState.Completed
}

internal fun mapExtraUnifiedTasks(
    exportJobs: List<ExportJob>,
    subtitleJobs: Map<String, SubtitleTaskState>,
    language: AppLanguage = AppLanguage.ZH_CN,
    uploadTasks: List<UploadTask> = emptyList(),
): List<UnifiedTaskItem> {
    val exportItems = exportJobs.map { job ->
        val uiState = when (job.phase) {
            ExportPhase.RUNNING -> ConversionUiState.Running
            ExportPhase.COMPLETED -> ConversionUiState.Completed
            ExportPhase.FAILED -> ConversionUiState.Failed
            ExportPhase.CANCELLED -> ConversionUiState.Cancelled
        }
        UnifiedTaskItem(
            id = job.id,
            kind = UnifiedTaskKind.EXPORT,
            title = job.projectName.ifBlank { I18nCatalog.tr(language, "剪辑成片") },
            subtitle = job.subtitle?.takeIf { it.isNotBlank() } ?: I18nCatalog.format(language, "项目 ID：{0}", job.projectId),
            folder = job.output?.parentFile,
            outputFile = job.output,
            state = uiState,
            progress = job.progress.coerceIn(0f, 1f),
            message = job.message,
            canCancel = job.phase == ExportPhase.RUNNING,
            canDismiss = job.phase != ExportPhase.RUNNING,
        )
    }

    val subtitleItems = subtitleJobs.entries.map { (key, s) ->
        val target = File(key)
        val isSingleVideoKey = key.endsWith(".mp4", ignoreCase = true) ||
            key.endsWith(".flv", ignoreCase = true) ||
            key.endsWith(".mkv", ignoreCase = true)
        val folder = if (target.isFile || isSingleVideoKey) target.parentFile else target
        val localizedPhase = I18nCatalog.tr(language, s.phase)
        val msg = buildString {
            append(localizedPhase)
            if (s.message.isNotBlank()) append(" · ").append(s.message)
            if (s.count > 0 && !s.busy) append(I18nCatalog.format(language, "（{0} 句）", s.count))
        }
        UnifiedTaskItem(
            id = key,
            kind = UnifiedTaskKind.SUBTITLE,
            title = target.name.ifBlank { key },
            subtitle = I18nCatalog.format(language, "位置：{0}", target.absolutePath),
            folder = folder,
            outputFile = null,
            state = mapSubtitleUiState(s),
            progress = s.progress.coerceIn(0f, 1f),
            message = msg,
            canCancel = s.busy,
            canDismiss = false,
        )
    }

    val uploadItems = uploadTasks.map { task ->
        val uiState = when (task.phase) {
            UploadPhase.QUEUED -> ConversionUiState.Queued
            UploadPhase.UPLOADING -> ConversionUiState.Running
            UploadPhase.COMPLETED -> ConversionUiState.Completed
            UploadPhase.FAILED -> ConversionUiState.Failed
            UploadPhase.CANCELLED -> ConversionUiState.Cancelled
        }
        val speedSuffix = if (task.phase == UploadPhase.UPLOADING && task.speedBytesPerSec > 0L) {
            " · ${Format.formatBytes(task.speedBytesPerSec)}/s"
        } else {
            ""
        }
        val partCount = maxOf(task.files.size, task.expectedPartCount)
        val subText = buildString {
            if (task.totalBytes > 0L) {
                append(Format.formatBytes(task.uploadedBytes))
                append(" / ")
                append(Format.formatBytes(task.totalBytes))
            }
            if (partCount > 1) {
                if (isNotEmpty()) append(" · ")
                append("${partCount}P")
            }
            append(speedSuffix)
        }
        val isActive = task.phase == UploadPhase.QUEUED || task.phase == UploadPhase.UPLOADING
        UnifiedTaskItem(
            id = task.id,
            kind = UnifiedTaskKind.UPLOAD,
            title = task.label.ifBlank { I18nCatalog.tr(language, "B站投稿") },
            subtitle = subText,
            folder = task.sessionDir ?: task.files.firstOrNull()?.parentFile,
            outputFile = null,
            state = uiState,
            progress = task.progress.coerceIn(0f, 1f),
            message = task.message,
            canCancel = isActive,
            canDismiss = !isActive,
            canRetry = task.phase == UploadPhase.FAILED || task.phase == UploadPhase.CANCELLED,
            externalUrl = task.watchUrl,
        )
    }

    return (exportItems + subtitleItems + uploadItems).sortedBy { item ->
        when (item.state) {
            ConversionUiState.Running -> 0
            ConversionUiState.Queued -> 1
            ConversionUiState.Failed -> 2
            ConversionUiState.Cancelled -> 3
            ConversionUiState.Completed -> 4
            ConversionUiState.Empty -> 5
        }
    }
}
