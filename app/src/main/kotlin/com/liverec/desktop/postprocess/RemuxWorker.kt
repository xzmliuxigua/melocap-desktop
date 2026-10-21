package com.liverec.desktop.postprocess

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.recorder.RecordingStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object RemuxWorker {

    private const val TAG = "RemuxWorker"

    suspend fun remuxToMp4(
        sessionDir: File,
        ffmpegBin: String = FFmpegEngine.resolveFfmpegPath(),
        onProgress: (Float) -> Unit = {},
    ): File? = withContext(Dispatchers.IO) {
        val segments = RecordingStorage.segments(sessionDir)
        if (segments.isEmpty()) {
            AppLog.w(TAG, "没有可用的分段文件：${sessionDir.name}")
            return@withContext null
        }

        val targetMp4 = File(sessionDir, RecordingStorage.MP4_NAME)
        val tmpMp4 = File(sessionDir, "${RecordingStorage.MP4_NAME}.tmp")

        val meta = SessionMetaStore.read(sessionDir)
        val totalDurationMillis = if (meta != null && meta.durationMillis > 0L) {
            meta.durationMillis
        } else {
            segments.sumOf { FFmpegEngine.probeDurationMillis(it, ffmpegBin) }
        }

        val concatListFile = File(sessionDir, "concat_list.txt")
        val args = if (segments.size == 1) {
            listOf(
                "-y",
                "-i", segments.first().absolutePath,
                "-c", "copy",
                "-movflags", "+faststart",
                tmpMp4.absolutePath,
            )
        } else {
            // 生成 concat 文本，转义单引号与反斜杠
            val content = segments.joinToString("\n") { seg ->
                val escaped = seg.absolutePath.replace("\\", "/").replace("'", "'\\''")
                "file '$escaped'"
            }
            concatListFile.writeText(content, Charsets.UTF_8)
            listOf(
                "-y",
                "-f", "concat",
                "-safe", "0",
                "-i", concatListFile.absolutePath,
                "-c", "copy",
                "-movflags", "+faststart",
                tmpMp4.absolutePath,
            )
        }

        try {
            val success = FFmpegEngine.execute(
                args = args,
                ffmpegBin = ffmpegBin,
                totalDurationMillis = totalDurationMillis,
                onProgress = { progress -> onProgress(progress.percentage) },
            )

            if (success && tmpMp4.exists() && tmpMp4.length() > 0L) {
                if (targetMp4.exists()) targetMp4.delete()
                if (tmpMp4.renameTo(targetMp4)) {
                    AppLog.i(TAG, "无损转封装 MP4 成功：${targetMp4.name} (${RecordingStorage.formatSize(targetMp4.length())})")
                    return@withContext targetMp4
                } else {
                    AppLog.e(TAG, "临时文件重命名失败：${tmpMp4.name}")
                }
            }
            null
        } finally {
            if (concatListFile.exists()) concatListFile.delete()
            if (tmpMp4.exists()) tmpMp4.delete()
        }
    }

    suspend fun remuxToMkvWithSubtitles(
        sessionDir: File,
        ffmpegBin: String = FFmpegEngine.resolveFfmpegPath(),
        onProgress: (Float) -> Unit = {},
    ): File? = withContext(Dispatchers.IO) {
        val targetMkv = File(sessionDir, RecordingStorage.MKV_NAME)
        val tmpMkv = File(sessionDir, "${RecordingStorage.MKV_NAME}.tmp")
        val assFile = File(sessionDir, "danmaku.ass")

        val mp4File = File(sessionDir, RecordingStorage.MP4_NAME)
        val inputSource = if (mp4File.exists() && mp4File.length() > 0L) {
            mp4File
        } else {
            remuxToMp4(sessionDir, ffmpegBin, onProgress) ?: return@withContext null
        }

        val totalDurationMillis = FFmpegEngine.probeDurationMillis(inputSource, ffmpegBin)

        val args = if (assFile.exists()) {
            listOf(
                "-y",
                "-i", inputSource.absolutePath,
                "-i", assFile.absolutePath,
                "-c", "copy",
                "-c:s", "ass",
                "-metadata:s:s:0", "title=Live Danmaku",
                tmpMkv.absolutePath,
            )
        } else {
            listOf(
                "-y",
                "-i", inputSource.absolutePath,
                "-c", "copy",
                tmpMkv.absolutePath,
            )
        }

        try {
            val success = FFmpegEngine.execute(
                args = args,
                ffmpegBin = ffmpegBin,
                totalDurationMillis = totalDurationMillis,
                onProgress = { progress -> onProgress(progress.percentage) },
            )

            if (success && tmpMkv.exists() && tmpMkv.length() > 0L) {
                if (targetMkv.exists()) targetMkv.delete()
                if (tmpMkv.renameTo(targetMkv)) {
                    AppLog.i(TAG, "封装软字幕 MKV 成功：${targetMkv.name}")
                    return@withContext targetMkv
                }
            }
            null
        } finally {
            if (tmpMkv.exists()) tmpMkv.delete()
        }
    }
}
