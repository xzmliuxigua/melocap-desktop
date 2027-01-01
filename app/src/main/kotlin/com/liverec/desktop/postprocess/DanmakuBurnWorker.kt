package com.liverec.desktop.postprocess

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.danmaku.DanmakuChatLayout
import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.danmaku.EmoteImages
import com.liverec.desktop.danmaku.GiftBannerLogic
import com.liverec.desktop.danmaku.LoadedSkiaEmotes
import com.liverec.desktop.danmaku.isGiftBannerEvent
import com.liverec.desktop.danmaku.isScrollingDanmaku
import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.recorder.RecordingStorage
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** 一次整场硬压制的图层与显示模式快照。 */
data class DanmakuBurnOptions(
    val includeNormal: Boolean = true,
    val includeGiftBanners: Boolean = true,
    val includeSuperChat: Boolean = true,
    val displayMode: DanmakuDisplayMode? = null,
) {
    val hasAnyLayer: Boolean get() = includeNormal || includeGiftBanners || includeSuperChat
}

internal enum class DanmakuBurnStrategy { SKIP, SKIA, ASS }

internal fun DanmakuOverlaySpec.hasSelectedDanmaku(): Boolean = resolvedItems().any { item ->
    when {
        item.kind == DanmakuKind.SUPER_CHAT -> effectiveIncludeSuperChat
        effectiveStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM ->
            DanmakuChatLayout.isChatStreamItem(
                item = item,
                includeNormal = effectiveIncludeNormal,
                includeGifts = effectiveIncludeGiftBanners && effectiveStyle.chatShowGifts,
                sessionPlatform = sessionPlatform,
                showChatGifts = effectiveStyle.chatShowGifts,
            )
        item.isGiftBannerEvent(sessionPlatform) -> effectiveIncludeGiftBanners
        item.isScrollingDanmaku(sessionPlatform) -> effectiveIncludeNormal
        else -> false
    }
}

object DanmakuBurnWorker {

    private const val TAG = "DanmakuBurnWorker"

    internal fun resolveBurnStrategy(
        spec: DanmakuOverlaySpec,
        reliableDimensions: Boolean,
        totalDurationMillis: Long,
    ): DanmakuBurnStrategy = when {
        !spec.hasSelectedDanmaku() -> DanmakuBurnStrategy.SKIP
        reliableDimensions && totalDurationMillis > 0L && spec.shouldUseSkiaOverlay() -> DanmakuBurnStrategy.SKIA
        else -> DanmakuBurnStrategy.ASS
    }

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

    /** 带 Skia 透明 BGRA 弹幕叠层的 FFmpeg 硬压制参数。 */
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

    /**
     * 快速检测场次是否存在可按给定选项与过滤规则硬压制的弹幕数据（用于在入队压制前跳过零弹幕场次）。
     */
    fun hasBurnableDanmaku(
        sessionDir: File,
        options: DanmakuBurnOptions = DanmakuBurnOptions(),
        style: DanmakuStyleConfig? = null,
        filter: DanmakuFilterConfig? = null,
    ): Boolean {
        if (!options.hasAnyLayer) return false
        val storedConfig = runCatching { MonitorHost.store.config.value }.getOrNull()
        val baseStyle = (style ?: storedConfig?.danmakuStyle ?: DanmakuStyleConfig()).sanitized()
        val effectiveStyle = (options.displayMode?.let { baseStyle.copy(displayMode = it) } ?: baseStyle).sanitized()
        val effectiveFilter = (filter ?: storedConfig?.danmakuFilter ?: DanmakuFilterConfig()).sanitized()
        val hasStructuredDanmaku = DanmakuStore.fileOf(sessionDir).isFile
        val loaded = DanmakuStore.read(sessionDir)
        val externalAssFile = RecordingStorage.danmakuAssIn(sessionDir)
        val useLegacyAss = effectiveStyle.displayMode == DanmakuDisplayMode.SCROLLING &&
            !hasStructuredDanmaku && externalAssFile.isFile && externalAssFile.length() > 0L &&
            options.includeNormal && options.includeSuperChat && options.includeGiftBanners &&
            effectiveStyle.showNormal && effectiveStyle.showSuperChat && filter == null &&
            effectiveFilter == DanmakuFilterConfig().sanitized()
        if (useLegacyAss) return true
        if (loaded.isEmpty()) return false
        val sessionPlatform = SessionMetaStore.read(sessionDir)?.platform
        val spec = DanmakuOverlaySpec(
            items = loaded,
            includeNormal = options.includeNormal,
            includeSuperChat = options.includeSuperChat,
            style = effectiveStyle,
            filter = effectiveFilter,
            includeGiftBanners = options.includeGiftBanners,
            sessionPlatform = sessionPlatform,
        )
        return spec.hasSelectedDanmaku()
    }

    /** 保留三层开关版本的尾随进度 lambda 调用方式。 */
    suspend fun burnDanmaku(
        sessionDir: File,
        ffmpegBin: String = FFmpegEngine.resolveFfmpegPath(),
        hwPreference: String = "auto",
        options: DanmakuBurnOptions = DanmakuBurnOptions(),
        onProgress: (Float) -> Unit,
    ): File? = burnDanmaku(sessionDir, ffmpegBin, hwPreference, options, onProgress, style = null, filter = null)

    /** 保留 master 中第四个位置参数为进度回调的旧调用方式。 */
    suspend fun burnDanmaku(
        sessionDir: File,
        ffmpegBin: String = FFmpegEngine.resolveFfmpegPath(),
        hwPreference: String = "auto",
        progressCallback: (Float) -> Unit,
        style: DanmakuStyleConfig? = null,
        filter: DanmakuFilterConfig? = null,
    ): File? = burnDanmaku(sessionDir, ffmpegBin, hwPreference, DanmakuBurnOptions(), progressCallback, style, filter)

    suspend fun burnDanmaku(
        sessionDir: File,
        ffmpegBin: String = FFmpegEngine.resolveFfmpegPath(),
        hwPreference: String = "auto",
        options: DanmakuBurnOptions = DanmakuBurnOptions(),
        onProgress: (Float) -> Unit = {},
        style: DanmakuStyleConfig? = null,
        filter: DanmakuFilterConfig? = null,
    ): File? = withContext(Dispatchers.IO) {
        if (!options.hasAnyLayer) {
            AppLog.i(TAG, "未勾选弹幕压制图层，跳过硬压制：${sessionDir.name}")
            return@withContext null
        }

        val storedConfig = runCatching { MonitorHost.store.config.value }.getOrNull()
        val baseStyle = (style ?: storedConfig?.danmakuStyle ?: DanmakuStyleConfig()).sanitized()
        val effectiveStyle = (options.displayMode?.let { baseStyle.copy(displayMode = it) } ?: baseStyle).sanitized()
        // 新过滤配置已经兼容旧版去重开关，不再另行 collapse，避免重复折叠和密度限流。
        val effectiveFilter = (filter ?: storedConfig?.danmakuFilter ?: DanmakuFilterConfig()).sanitized()
        val sessionPlatform = SessionMetaStore.read(sessionDir)?.platform
        val hasStructuredDanmaku = DanmakuStore.fileOf(sessionDir).isFile
        val loaded = DanmakuStore.read(sessionDir)
        val externalAssFile = RecordingStorage.danmakuAssIn(sessionDir)
        // 保留 master 对仅剩外挂 ASS 的旧资料的兼容，但分层筛选、聊天流模式或显式过滤不能沿用旧 ASS。
        val useLegacyAss = effectiveStyle.displayMode == DanmakuDisplayMode.SCROLLING &&
            !hasStructuredDanmaku && externalAssFile.isFile && externalAssFile.length() > 0L &&
            options.includeNormal && options.includeSuperChat && options.includeGiftBanners &&
            effectiveStyle.showNormal && effectiveStyle.showSuperChat && filter == null &&
            effectiveFilter == DanmakuFilterConfig().sanitized()
        if (loaded.isEmpty() && !useLegacyAss) {
            AppLog.w(TAG, "该场录制没有可用的结构化弹幕，无需硬压制：${sessionDir.name}")
            return@withContext null
        }

        // 只从未压制的 MP4、MKV 或原始分段起步，绝不重复叠加已压制成品。
        val inputSource = RecordingStorage.cleanVideoIn(sessionDir)
            ?: RemuxWorker.remuxToMp4(sessionDir, ffmpegBin, onProgress)
            ?: run {
                AppLog.e(TAG, "无法生成干净的基底视频，硬压制中止：${sessionDir.name}")
                return@withContext null
            }

        val probed = MediaProbe.probe(inputSource, ffmpegBin)
        val reliableDimensions = probed.width > 0 && probed.height > 0
        val totalDurationMillis = probed.durationMillis.takeIf { it > 0L }
            ?: FFmpegEngine.probeDurationMillis(inputSource, ffmpegBin)
        val videoWidth = probed.width.takeIf { it > 0 } ?: 1920
        val videoHeight = probed.height.takeIf { it > 0 } ?: 1080
        val videoFps = probed.fps.takeIf { it in 1.0..120.0 } ?: 30.0

        // 若视频曾删段合并，先映射到当前媒体时间轴，再统一过滤且只过滤一次。
        val timeline = SessionMediaTimeline.read(inputSource)
        val aligned = if (timeline != null && timeline.spans.isNotEmpty()) timeline.mapDanmakuToMedia(loaded) else loaded
        val unresolvedSpec = DanmakuOverlaySpec(
            items = aligned,
            includeNormal = options.includeNormal,
            includeSuperChat = options.includeSuperChat,
            style = effectiveStyle,
            filter = effectiveFilter,
            includeGiftBanners = options.includeGiftBanners,
            sessionPlatform = sessionPlatform,
        )
        val spec = unresolvedSpec.copy(items = unresolvedSpec.resolvedItems(), filter = null)
        val strategy = if (useLegacyAss) DanmakuBurnStrategy.ASS else {
            resolveBurnStrategy(spec, reliableDimensions, totalDurationMillis)
        }
        if (strategy == DanmakuBurnStrategy.SKIP) {
            AppLog.w(TAG, "所选图层没有可压制的弹幕：${sessionDir.name}")
            return@withContext null
        }

        // 缺失外挂 ASS 时仍按需补建；不覆盖现有文件，也不将本次勾选的图层快照发布给外部播放器。
        if ((!externalAssFile.exists() || externalAssFile.length() == 0L) && spec.hasSelectedDanmaku()) {
            AtomicFiles.writeTextAtomic(
                externalAssFile,
                DanmakuExport.toCombinedAss(
                    items = spec.items,
                    width = videoWidth,
                    height = videoHeight,
                    style = spec.effectiveStyle,
                    includeGiftBanners = true,
                    sessionPlatform = spec.sessionPlatform,
                ),
                Charsets.UTF_8,
            )
            AppLog.i(TAG, "从 danmaku.jsonl 重新生成了 danmaku.ass")
        }

        val useSkiaOverlay = strategy == DanmakuBurnStrategy.SKIA
        val nonce = UUID.randomUUID().toString().take(8)
        val targetFile = RecordingStorage.danmakuMp4In(sessionDir)
        val tmpFile = File(sessionDir, "${targetFile.name}.$nonce.tmp")
        var burnAssTmpFile: File? = null
        var loadedEmotes: LoadedSkiaEmotes? = null
        var loadedGiftIcons: LoadedSkiaEmotes? = null
        var loadedScAvatars: LoadedSkiaEmotes? = null
        var loadedChatAvatars: LoadedSkiaEmotes? = null
        var pendingOverlayResources: DanmakuOverlayResourceOwner? = null

        try {
            // 有结构化数据时总是使用按最新样式和筛选生成的临时 ASS，不回烧陈旧的 danmaku.ass。
            val effectiveAssFile = if (useSkiaOverlay) null else if (useLegacyAss) externalAssFile else {
                File(sessionDir, "danmaku.burn.$nonce.ass").also { tmpAss ->
                    burnAssTmpFile = tmpAss
                    tmpAss.writeText(
                        DanmakuExport.toCombinedAss(
                            items = spec.items,
                            width = videoWidth,
                            height = videoHeight,
                            includeNormal = spec.effectiveIncludeNormal,
                            includeSuperChat = spec.effectiveIncludeSuperChat,
                            style = spec.effectiveStyle,
                            includeGiftBanners = spec.effectiveIncludeGiftBanners,
                            sessionPlatform = spec.sessionPlatform,
                        ),
                        Charsets.UTF_8,
                    )
                }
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
                "准备开始弹幕硬压制（${if (useSkiaOverlay) "Skia 透明叠层" else "ASS 字幕"}），优先编码器：${primaryEncoder.displayName}",
            )
            val encodersToTry = if (primaryEncoder != GpuEncoder.CPU) {
                listOf(primaryEncoder, GpuEncoder.CPU)
            } else listOf(GpuEncoder.CPU)

            for (enc in encodersToTry) {
                currentCoroutineContext().ensureActive()
                if (tmpFile.exists()) tmpFile.delete()
                var abortRetryOnStuckWorker = false
                val success = if (useSkiaOverlay) {
                    // 每次尝试持有独立资源；上一轮资源归推流线程关闭，降级重试不能复用已关闭的 renderer/图片。
                    if (spec.hasAnyEmotes()) {
                        loadedEmotes = EmoteImages.preloadSkia(spec.items.filter { it.isScrollingDanmaku(sessionPlatform) })
                    }
                    if (spec.hasAnyGiftBanners()) {
                        runInterruptible {
                            // 在可中断块内保留所有权，即使返回边界遭到取消，外层 finally 仍可回收图标。
                            loadedGiftIcons = EmoteImages.preloadSkiaUrls(GiftBannerLogic.iconUrlsOf(spec.items, sessionPlatform))
                        }
                    }
                    if (spec.effectiveIncludeSuperChat) {
                        val scAvatarUrls = EmoteImages.avatarUrlsOf(
                            spec.items.filter { it.kind == DanmakuKind.SUPER_CHAT && !it.text.isNullOrBlank() },
                        )
                        if (scAvatarUrls.isNotEmpty()) {
                            runInterruptible {
                                loadedScAvatars = EmoteImages.preloadSkiaAvatars(scAvatarUrls)
                            }
                        }
                    }
                    if (spec.isChatStreamMode() && spec.effectiveStyle.chatShowAvatar) {
                        val visibleChatItems = com.liverec.desktop.danmaku.DanmakuChatLayout.prepareChatStreamItems(
                            items = spec.resolvedItems(),
                            includeNormal = spec.effectiveIncludeNormal,
                            includeGifts = spec.effectiveIncludeGiftBanners && spec.effectiveStyle.chatShowGifts,
                            sessionPlatform = spec.sessionPlatform,
                            showChatGifts = spec.effectiveStyle.chatShowGifts,
                        )
                        if (visibleChatItems.isNotEmpty()) {
                            runInterruptible(Dispatchers.IO) {
                                loadedChatAvatars = EmoteImages.preloadSkiaChatAvatarsForItems(
                                    items = visibleChatItems,
                                    sessionPlatform = spec.sessionPlatform,
                                )
                            }
                        }
                    }
                    val emotes = loadedEmotes?.images.orEmpty()
                    val renderer = DanmakuOverlayRenderer(
                        videoWidth = videoWidth,
                        videoHeight = videoHeight,
                        items = spec.items,
                        emoteImages = emotes,
                        includeNormal = spec.effectiveIncludeNormal,
                        includeSuperChat = spec.effectiveIncludeSuperChat,
                        style = spec.effectiveStyle,
                        includeGiftBanners = spec.effectiveIncludeGiftBanners,
                        sessionPlatform = spec.sessionPlatform,
                        giftIcons = loadedGiftIcons?.images.orEmpty(),
                        scAvatars = loadedScAvatars?.images.orEmpty(),
                        preloadMissingScAvatars = false,
                        chatAvatars = loadedChatAvatars?.images.orEmpty(),
                    )
                    val resources = DanmakuOverlayResourceOwner(
                        listOfNotNull(renderer, loadedEmotes, loadedGiftIcons, loadedScAvatars, loadedChatAvatars),
                    )
                    pendingOverlayResources = resources
                    loadedEmotes = null
                    loadedGiftIcons = null
                    loadedScAvatars = null
                    loadedChatAvatars = null
                    AppLog.i(TAG, "表情诊断（硬压制）：${renderer.emoteStatsReport(emotes.size)}")
                    val session = DanmakuOverlayStreamSession(renderer, totalDurationMillis, videoFps, resources)
                    // 线程启动成功后，renderer、表情、礼物图标和 SC 头像均由同一个资源令牌确定性释放。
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
                                FFmpegEngine.execute(
                                    args = overlayBurnArgs(
                                        inputPath = inputSource.absolutePath,
                                        overlayInputArgs = session.inputArgs,
                                        filterComplex = session.overlayFilter("[0:v]", 1, "[vout]"),
                                        encoderArgs = enc.encoderArgs(),
                                        outputPath = tmpFile.absolutePath,
                                    ),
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
                    } else execOk && !abortRetryOnStuckWorker
                } else {
                    FFmpegEngine.execute(
                        args = burnArgs(
                            inputPath = inputSource.absolutePath,
                            filter = FFmpegEngine.assFilterFor(checkNotNull(effectiveAssFile)),
                            encoderArgs = enc.encoderArgs(),
                            outputPath = tmpFile.absolutePath,
                        ),
                        ffmpegBin = ffmpegBin,
                        totalDurationMillis = totalDurationMillis,
                        onProgress = { progress -> onProgress(progress.percentage) },
                    )
                }

                currentCoroutineContext().ensureActive()
                if (success && tmpFile.isFile && tmpFile.length() > 0L) {
                    if (AtomicFiles.promoteTemp(tmpFile, targetFile, replaceExisting = true)) {
                        SessionMediaTimeline.syncMergedVideo(sessionDir, targetFile, sourceVideo = inputSource) { seg ->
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
                }
                AppLog.w(TAG, "使用编码器 ${enc.displayName} 压制失败${if (abortRetryOnStuckWorker) "，停止重试" else "，尝试降级"}")
                if (tmpFile.exists()) tmpFile.delete()
                if (abortRetryOnStuckWorker) break
            }
            AppLog.e(TAG, "弹幕硬压制全部编码通道失败")
            null
        } finally {
            try {
                DanmakuOverlayResourceOwner(
                    listOfNotNull(pendingOverlayResources, loadedEmotes, loadedGiftIcons, loadedScAvatars, loadedChatAvatars),
                ).close()
            } finally {
                if (tmpFile.exists()) tmpFile.delete()
                burnAssTmpFile?.let { if (it.exists()) it.delete() }
            }
        }
    }
}
