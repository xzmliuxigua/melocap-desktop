package com.liverec.desktop.postprocess

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuFilter
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.danmaku.EmoteImages
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.recorder.RecordingStorage
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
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

    /** 带 Skia 透明 BGRA 叠层（表情包 + 弹幕）的 FFmpeg 硬压制参数。 */
    internal fun overlayBurnArgs(
        inputPath: String,
        overlayInputArgs: List<String>,
        filterComplex: String,
        encoderArgs: List<String>,
        outputPath: String,
    ): List<String> = buildList {
        addAll(listOf("-y", "-i", inputPath))
        addAll(overlayInputArgs)
        addAll(listOf("-filter_complex", filterComplex, "-map", "[vout]", "-map", "0:a?"))
        addAll(encoderArgs)
        addAll(listOf("-pix_fmt", "yuv420p", "-c:a", "copy", "-movflags", "+faststart", "-f", "mp4", outputPath))
    }

    suspend fun burnDanmaku(
        sessionDir: File,
        ffmpegBin: String = FFmpegEngine.resolveFfmpegPath(),
        hwPreference: String = "auto",
        onProgress: (Float) -> Unit = {},
        style: DanmakuStyleConfig? = null,
        filter: DanmakuFilterConfig? = null,
    ): File? = withContext(Dispatchers.IO) {
        val targetFile = File(sessionDir, RecordingStorage.DANMAKU_MP4_NAME)
        val nonce = java.util.UUID.randomUUID().toString().take(8)
        val tmpFile = File(sessionDir, "${RecordingStorage.DANMAKU_MP4_NAME}.$nonce.tmp")
        var burnAssTmpFile: File? = null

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

        val probed = MediaProbe.probe(inputSource, ffmpegBin)
        val reliableDimensions = probed.width > 0 && probed.height > 0
        val totalDurationMillis = probed.durationMillis.takeIf { it > 0L }
            ?: FFmpegEngine.probeDurationMillis(inputSource, ffmpegBin)
        val videoWidth = probed.width.takeIf { it > 0 } ?: 1920
        val videoHeight = probed.height.takeIf { it > 0 } ?: 1080
        val videoFps = probed.fps.takeIf { it in 1.0..120.0 } ?: 30.0

        val storedConfig = runCatching { MonitorHost.store.config.value }.getOrNull()
        val effectiveStyle = (style ?: storedConfig?.danmakuStyle ?: DanmakuStyleConfig()).sanitized()
        val effectiveFilter = (filter ?: storedConfig?.danmakuFilter ?: DanmakuFilterConfig()).sanitized()

        // 优先从 danmaku.jsonl 读取结构化弹幕（包含表情包 URL），若视频曾删段合并则映射到当前媒体时间轴，再按统一过滤规则处理
        val hasStructuredDanmaku = DanmakuStore.hasDanmaku(sessionDir)
        val filteredItems: List<DanmakuItem> = if (hasStructuredDanmaku) {
            val loaded = DanmakuStore.read(sessionDir)
            val timeline = SessionMediaTimeline.read(inputSource)
            val aligned = if (timeline != null && timeline.spans.isNotEmpty()) {
                timeline.mapDanmakuToMedia(loaded)
            } else {
                loaded
            }
            DanmakuFilter.apply(aligned, effectiveFilter)
        } else {
            emptyList()
        }

        val hasVisibleStructuredItems = filteredItems.any { item ->
            item.text.isNotEmpty() && when (item.kind) {
                DanmakuKind.SUPER_CHAT -> effectiveStyle.showSuperChat
                else -> effectiveStyle.showNormal
            }
        }

        // 无论本次走 Skia 叠层还是 ASS，缺失 danmaku.ass 时始终按需补建，保持外部播放器软字幕兼容
        val assFile = File(sessionDir, "danmaku.ass")
        if ((!assFile.exists() || assFile.length() == 0L) && hasVisibleStructuredItems) {
            val assText = DanmakuExport.toCombinedAss(
                items = filteredItems,
                width = videoWidth,
                height = videoHeight,
                includeNormal = effectiveStyle.showNormal,
                includeSuperChat = effectiveStyle.showSuperChat,
                style = effectiveStyle,
            )
            AtomicFiles.writeTextAtomic(assFile, assText, Charsets.UTF_8)
            AppLog.i(TAG, "从 danmaku.jsonl 重新生成了 danmaku.ass")
        }

        val hasScrollingEmotes = reliableDimensions &&
            effectiveStyle.showNormal &&
            filteredItems.any { it.kind != DanmakuKind.SUPER_CHAT && it.emotes.isNotEmpty() }
        var loadedEmotes = if (hasScrollingEmotes && totalDurationMillis > 0L) {
            EmoteImages.preloadSkia(filteredItems)
        } else {
            null
        }
        var pendingOverlayResources: DanmakuOverlayResourceOwner? = null

        try {
            val useEmoteOverlay = reliableDimensions &&
                loadedEmotes?.images?.isNotEmpty() == true && totalDurationMillis > 0L

            // 有结构化弹幕且走 ASS 路径时，按当前最新 style + filter 生成临时烧录 ASS，避免沿用录播期陈旧 danmaku.ass
            val effectiveAssFile: File? = if (useEmoteOverlay) {
                null
            } else if (hasStructuredDanmaku) {
                if (!hasVisibleStructuredItems) {
                    null
                } else {
                    File(sessionDir, "danmaku.burn.$nonce.ass").also { tmpAss ->
                        burnAssTmpFile = tmpAss
                        val assText = DanmakuExport.toCombinedAss(
                            items = filteredItems,
                            width = videoWidth,
                            height = videoHeight,
                            includeNormal = effectiveStyle.showNormal,
                            includeSuperChat = effectiveStyle.showSuperChat,
                            style = effectiveStyle,
                        )
                        tmpAss.writeText(assText, Charsets.UTF_8)
                    }
                }
            } else {
                assFile.takeIf { it.exists() && it.length() > 0L }
            }

            if (!useEmoteOverlay && effectiveAssFile == null) {
                AppLog.w(TAG, "该场录制无可用弹幕，无需硬压制：${sessionDir.name}")
                return@withContext null
            }

            val primaryEncoder = when (hwPreference.lowercase()) {
                "nvenc" -> GpuEncoder.NVENC
                "qsv" -> GpuEncoder.QSV
                "amf" -> GpuEncoder.AMF
                "none" -> GpuEncoder.CPU
                else -> FFmpegEngine.detectEncoder(ffmpegBin)
            }

            AppLog.i(
                TAG,
                "准备开始弹幕硬压制（${if (useEmoteOverlay) "Skia 表情叠层" else "ASS 字幕"}），优先编码器：${primaryEncoder.displayName}",
            )

            val encodersToTry = if (primaryEncoder != GpuEncoder.CPU) {
                listOf(primaryEncoder, GpuEncoder.CPU)
            } else {
                listOf(GpuEncoder.CPU)
            }

            for (enc in encodersToTry) {
                if (tmpFile.exists()) tmpFile.delete()
                var abortRetryOnStuckWorker = false
                val success = if (useEmoteOverlay) {
                    val emotes = loadedEmotes ?: EmoteImages.preloadSkia(filteredItems).also { loadedEmotes = it }
                    val renderer = DanmakuOverlayRenderer(
                        videoWidth = videoWidth,
                        videoHeight = videoHeight,
                        items = filteredItems,
                        emoteImages = emotes.images,
                        includeNormal = effectiveStyle.showNormal,
                        includeSuperChat = effectiveStyle.showSuperChat,
                        style = effectiveStyle,
                    )
                    val resources = DanmakuOverlayResourceOwner(listOf(renderer, emotes))
                    pendingOverlayResources = resources
                    loadedEmotes = null
                    AppLog.i(TAG, "表情诊断（硬压制）：${renderer.emoteStatsReport(emotes.images.size)}")
                    val session = DanmakuOverlayStreamSession(renderer, totalDurationMillis, videoFps, resources)
                    // 线程启动成功后，renderer 和表情图均由推流线程释放。
                    pendingOverlayResources = null
                    val execOk = try {
                        coroutineScope {
                            var attemptDone = false
                            val cancelWatch = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                                try {
                                    awaitCancellation()
                                } finally {
                                    if (!attemptDone) session.requestStop()
                                }
                            }
                            try {
                                val args = overlayBurnArgs(
                                    inputPath = inputSource.absolutePath,
                                    overlayInputArgs = session.inputArgs,
                                    filterComplex = session.overlayFilter("[0:v]", 1, "[vout]"),
                                    encoderArgs = enc.encoderArgs(),
                                    outputPath = tmpFile.absolutePath,
                                )
                                FFmpegEngine.execute(
                                    args = args,
                                    ffmpegBin = ffmpegBin,
                                    totalDurationMillis = totalDurationMillis,
                                    onProgress = { progress -> onProgress(progress.percentage) },
                                )
                            } finally {
                                attemptDone = true
                                cancelWatch.cancel()
                            }
                        }
                    } finally {
                        if (!session.closeAndAwait(5_000L)) {
                            AppLog.w(TAG, "弹幕叠层推流线程超时未退出，中止降级重试以保护 Skia 资源")
                            abortRetryOnStuckWorker = true
                        }
                    }
                    if (execOk && session.streamFailure != null) {
                        AppLog.w(TAG, "弹幕叠层推流存在异常，拒绝产出缺弹幕成品：${session.streamFailure?.message}")
                        false
                    } else {
                        execOk && !abortRetryOnStuckWorker
                    }
                } else {
                    val args = burnArgs(
                        inputPath = inputSource.absolutePath,
                        filter = FFmpegEngine.assFilterFor(effectiveAssFile!!),
                        encoderArgs = enc.encoderArgs(),
                        outputPath = tmpFile.absolutePath,
                    )
                    FFmpegEngine.execute(
                        args = args,
                        ffmpegBin = ffmpegBin,
                        totalDurationMillis = totalDurationMillis,
                        onProgress = { progress -> onProgress(progress.percentage) },
                    )
                }

                if (success && tmpFile.exists() && tmpFile.length() > 0L) {
                    if (AtomicFiles.promoteTemp(tmpFile, targetFile, replaceExisting = true)) {
                        val dir = targetFile.parentFile
                        val mp4Candidate = File(dir, RecordingStorage.MP4_NAME).takeIf { it.isFile && it != targetFile }
                        SessionMediaTimeline.syncMergedVideo(dir, targetFile, sourceVideo = mp4Candidate) { seg ->
                            MediaProbe.probe(seg, ffmpegBin).durationMillis
                        }
                        AppLog.i(
                            TAG,
                            "弹幕硬压制完成：${targetFile.name} (${RecordingStorage.formatSize(targetFile.length())})",
                        )
                        return@withContext targetFile
                    }
                    AppLog.e(TAG, "硬压制成品原子替换失败（目标文件可能被播放器占用）：${targetFile.name}")
                    return@withContext null
                } else {
                    AppLog.w(TAG, "使用编码器 ${enc.displayName} 压制失败${if (abortRetryOnStuckWorker) "，停止重试" else "，尝试降级"}")
                    if (tmpFile.exists()) tmpFile.delete()
                    if (abortRetryOnStuckWorker) break
                }
            }

            AppLog.e(TAG, "弹幕硬压制全部编码通道失败")
            null
        } finally {
            try {
                (pendingOverlayResources ?: loadedEmotes)?.close()
            } finally {
                if (tmpFile.exists()) tmpFile.delete()
                burnAssTmpFile?.let { if (it.exists()) it.delete() }
            }
        }
    }
}
