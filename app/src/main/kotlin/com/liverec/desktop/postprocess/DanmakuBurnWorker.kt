package com.liverec.desktop.postprocess

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.recorder.RecordingStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object DanmakuBurnWorker {

    private const val TAG = "DanmakuBurnWorker"

    /**
     * 输出名是 `xxx.mp4.tmp`，FFmpeg 认不出 `.tmp` 容器，必须显式给 `-f mp4`。
     * 详见 [RemuxWorker.mp4Args] 的说明。
     */
    internal fun burnArgs(
        inputPath: String,
        filter: String,
        encoderArgs: List<String>,
        outputPath: String,
    ): List<String> = buildList {
        addAll(listOf("-y", "-i", inputPath, "-vf", filter))
        addAll(encoderArgs)
        addAll(listOf("-c:a", "copy", "-f", "mp4", outputPath))
    }

    suspend fun burnDanmaku(
        sessionDir: File,
        ffmpegBin: String = FFmpegEngine.resolveFfmpegPath(),
        hwPreference: String = "auto",
        onProgress: (Float) -> Unit = {},
    ): File? = withContext(Dispatchers.IO) {
        val targetFile = File(sessionDir, RecordingStorage.DANMAKU_MP4_NAME)
        val tmpFile = File(sessionDir, "${RecordingStorage.DANMAKU_MP4_NAME}.tmp")

        // 确保有可用的输入视频
        val mp4File = File(sessionDir, RecordingStorage.MP4_NAME)
        val inputSource = if (mp4File.exists() && mp4File.length() > 0L) {
            mp4File
        } else {
            RemuxWorker.remuxToMp4(sessionDir, ffmpegBin, onProgress) ?: run {
                AppLog.e(TAG, "无法生成基底 MP4 视频，硬压制中止：${sessionDir.name}")
                return@withContext null
            }
        }

        // 确保有 danmaku.ass 字幕文件
        val assFile = File(sessionDir, "danmaku.ass")
        if (!assFile.exists() || assFile.length() == 0L) {
            if (DanmakuStore.hasDanmaku(sessionDir)) {
                val items = DanmakuStore.read(sessionDir)
                if (items.isNotEmpty()) {
                    val assText = DanmakuExport.toAss(items, 1920, 1080)
                    assFile.writeText(assText, Charsets.UTF_8)
                    AppLog.i(TAG, "从 danmaku.jsonl 重新生成了 danmaku.ass")
                }
            }
        }

        if (!assFile.exists() || assFile.length() == 0L) {
            AppLog.w(TAG, "该场录制无弹幕文件，无需硬压制：${sessionDir.name}")
            return@withContext null
        }

        val totalDurationMillis = FFmpegEngine.probeDurationMillis(inputSource, ffmpegBin)

        // Windows 平台 FFmpeg 滤镜路径转义：反斜杠转斜杠、冒号转义
        val escapedPath = assFile.absolutePath
            .replace("\\", "/")
            .replace(":", "\\:")
            .replace("'", "'\\''")

        val vfFilter = "ass='$escapedPath'"

        val primaryEncoder = when (hwPreference.lowercase()) {
            "nvenc" -> GpuEncoder.NVENC
            "qsv" -> GpuEncoder.QSV
            "amf" -> GpuEncoder.AMF
            "none" -> GpuEncoder.CPU
            else -> FFmpegEngine.detectEncoder(ffmpegBin)
        }

        AppLog.i(TAG, "准备开始弹幕硬压制，优先使用编码器：${primaryEncoder.displayName}")

        val encodersToTry = if (primaryEncoder != GpuEncoder.CPU) {
            listOf(primaryEncoder, GpuEncoder.CPU)
        } else {
            listOf(GpuEncoder.CPU)
        }

        for (enc in encodersToTry) {
            val args = burnArgs(
                inputPath = inputSource.absolutePath,
                filter = vfFilter,
                encoderArgs = enc.encoderArgs(),
                outputPath = tmpFile.absolutePath,
            )

            val success = FFmpegEngine.execute(
                args = args,
                ffmpegBin = ffmpegBin,
                totalDurationMillis = totalDurationMillis,
                onProgress = { progress -> onProgress(progress.percentage) },
            )

            if (success && tmpFile.exists() && tmpFile.length() > 0L) {
                if (targetFile.exists()) targetFile.delete()
                if (tmpFile.renameTo(targetFile)) {
                    AppLog.i(
                        TAG,
                        "弹幕硬压制完成：${targetFile.name} (${RecordingStorage.formatSize(targetFile.length())})",
                    )
                    return@withContext targetFile
                }
            } else {
                AppLog.w(TAG, "使用编码器 ${enc.displayName} 压制失败，尝试降级")
                if (tmpFile.exists()) tmpFile.delete()
            }
        }

        AppLog.e(TAG, "弹幕硬压制全部编码通道失败")
        null
    }
}
