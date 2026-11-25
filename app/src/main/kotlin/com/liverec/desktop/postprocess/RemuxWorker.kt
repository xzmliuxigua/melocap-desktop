package com.liverec.desktop.postprocess

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.recorder.RecordingStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object RemuxWorker {

    private const val TAG = "RemuxWorker"

    /**
     * 输出名是 `xxx.mp4.tmp`——FFmpeg 只看最后一个扩展名，`.tmp` 它不认识，
     * 会直接报 `Unable to choose an output format` 并以 -22 退出。
     * 所以每一条输出到 `.tmp` 的命令都必须显式声明 `-f`。
     */
    internal fun mp4Args(inputPath: String, outputPath: String): List<String> = listOf(
        "-y",
        "-i", inputPath,
        "-c", "copy",
        "-movflags", "+faststart",
        "-f", "mp4",
        outputPath,
    )

    internal fun concatMp4Args(concatListPath: String, outputPath: String): List<String> = listOf(
        "-y",
        "-f", "concat",
        "-safe", "0",
        "-i", concatListPath,
        "-c", "copy",
        "-movflags", "+faststart",
        "-f", "mp4",
        outputPath,
    )

    internal fun mkvArgs(inputPath: String, assPath: String?, outputPath: String): List<String> =
        if (assPath != null) {
            listOf(
                "-y",
                "-i", inputPath,
                "-i", assPath,
                "-c", "copy",
                "-c:s", "ass",
                "-metadata:s:s:0", "title=Live Danmaku",
                "-f", "matroska",
                outputPath,
            )
        } else {
            listOf(
                "-y",
                "-i", inputPath,
                "-c", "copy",
                "-f", "matroska",
                outputPath,
            )
        }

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
        val nonce = java.util.UUID.randomUUID().toString().take(8)
        val tmpMp4 = File(sessionDir, "${RecordingStorage.MP4_NAME}.$nonce.tmp")

        val meta = SessionMetaStore.read(sessionDir)
        val totalDurationMillis = if (meta != null && meta.durationMillis > 0L) {
            meta.durationMillis
        } else {
            segments.sumOf { FFmpegEngine.probeDurationMillis(it, ffmpegBin) }
        }

        val concatListFile = File(sessionDir, "concat_list.$nonce.txt")
        val args = if (segments.size == 1) {
            mp4Args(segments.first().absolutePath, tmpMp4.absolutePath)
        } else {
            // 生成 concat 文本，转义单引号与反斜杠
            val content = segments.joinToString("\n") { seg ->
                val escaped = seg.absolutePath.replace("\\", "/").replace("'", "'\\''")
                "file '$escaped'"
            }
            AtomicFiles.writeTextAtomic(concatListFile, content, Charsets.UTF_8)
            concatMp4Args(concatListFile.absolutePath, tmpMp4.absolutePath)
        }

        try {
            val success = FFmpegEngine.execute(
                args = args,
                ffmpegBin = ffmpegBin,
                totalDurationMillis = totalDurationMillis,
                onProgress = { progress -> onProgress(progress.percentage) },
            )

            if (success && tmpMp4.exists() && tmpMp4.length() > 0L) {
                if (AtomicFiles.promoteTemp(tmpMp4, targetMp4, replaceExisting = true)) {
                    SessionMediaTimeline.syncMergedVideo(targetMp4.parentFile, targetMp4) { seg ->
                        com.liverec.desktop.player.MediaProbe.probe(seg, ffmpegBin).durationMillis
                    }
                    AppLog.i(TAG, "无损转封装 MP4 成功：${targetMp4.name} (${RecordingStorage.formatSize(targetMp4.length())})")
                    return@withContext targetMp4
                } else {
                    AppLog.e(TAG, "临时文件原子替换失败：${tmpMp4.name}")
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
        val nonce = java.util.UUID.randomUUID().toString().take(8)
        val tmpMkv = File(sessionDir, "${RecordingStorage.MKV_NAME}.$nonce.tmp")
        val assFile = File(sessionDir, "danmaku.ass")

        val mp4File = File(sessionDir, RecordingStorage.MP4_NAME)
        val inputSource = if (mp4File.exists() && mp4File.length() > 0L) {
            mp4File
        } else {
            remuxToMp4(sessionDir, ffmpegBin, onProgress) ?: return@withContext null
        }

        val totalDurationMillis = FFmpegEngine.probeDurationMillis(inputSource, ffmpegBin)

        val args = mkvArgs(
            inputPath = inputSource.absolutePath,
            assPath = assFile.absolutePath.takeIf { assFile.exists() },
            outputPath = tmpMkv.absolutePath,
        )

        try {
            val success = FFmpegEngine.execute(
                args = args,
                ffmpegBin = ffmpegBin,
                totalDurationMillis = totalDurationMillis,
                onProgress = { progress -> onProgress(progress.percentage) },
            )

            if (success && tmpMkv.exists() && tmpMkv.length() > 0L) {
                if (AtomicFiles.promoteTemp(tmpMkv, targetMkv, replaceExisting = true)) {
                    SessionMediaTimeline.syncMergedVideo(
                        targetMkv.parentFile,
                        targetMkv,
                        sourceVideo = inputSource.takeIf { it.isFile },
                    ) { seg ->
                        com.liverec.desktop.player.MediaProbe.probe(seg, ffmpegBin).durationMillis
                    }
                    AppLog.i(TAG, "封装软字幕 MKV 成功：${targetMkv.name}")
                    return@withContext targetMkv
                } else {
                    AppLog.e(TAG, "MKV 临时文件原子替换失败：${tmpMkv.name}")
                }
            }
            null
        } finally {
            if (tmpMkv.exists()) tmpMkv.delete()
        }
    }
}
