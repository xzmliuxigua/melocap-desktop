package com.liverec.desktop.editing

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuFilter
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.danmaku.EmoteImages
import com.liverec.desktop.danmaku.GiftBannerLogic
import com.liverec.desktop.danmaku.GiftMeta
import com.liverec.desktop.danmaku.LoadedSkiaEmotes
import com.liverec.desktop.danmaku.SuperChatLogic
import com.liverec.desktop.danmaku.isGiftBannerEvent
import com.liverec.desktop.danmaku.isScrollingDanmaku
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.export.MediaPathLeases
import com.liverec.desktop.player.MediaInfo
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.postprocess.DanmakuOverlayRenderer
import com.liverec.desktop.postprocess.DanmakuOverlayResourceOwner
import com.liverec.desktop.postprocess.DanmakuOverlaySpec
import com.liverec.desktop.postprocess.DanmakuBurnStrategy
import com.liverec.desktop.postprocess.DanmakuBurnWorker
import com.liverec.desktop.postprocess.DanmakuOverlayStreamSession
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.postprocess.GpuEncoder
import com.liverec.desktop.postprocess.hasSelectedDanmaku
import com.liverec.desktop.postprocess.SessionMediaTimeline
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.RecordingCleaner
import com.liverec.desktop.recorder.RecordingStorage
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes

/**
 * 一份导出计划渲染出来的产物。
 *
 * [notes] 是从计划里带过来的 —— 「要的比素材长、只取到了末尾」那句话必须跟到用户眼前，
 * 在这一层丢掉它，用户就只会拿到一个莫名短了一截的成片。
 */
sealed interface FilmOutcome {
    data class Done(
        val output: File,
        val bytes: Long,
        val durationMillis: Long,
        val notes: List<String>,
    ) : FilmOutcome

    data class Failed(val reason: String) : FilmOutcome
}

/**
 * 一份切片在探测之后得到的形状。决定它在 filter graph 里怎么归一化。
 */
internal data class SliceShape(
    val width: Int,
    val height: Int,
    val fps: Double,
    val hasVideo: Boolean,
    val hasAudio: Boolean,
    val isStill: Boolean = false,
)

/**
 * 成片画布：所有切片都要被缩放/补边到这个尺寸。
 *
 * **宽高必须是偶数** —— 奇数尺寸会让 `yuv420p` 与 NVENC 直接失败，
 * 而报错是「height not divisible by 2」这种跟「剪辑」毫无关系的话。
 */
internal data class Canvas(val width: Int, val height: Int, val fps: Double)

/** 把一个值向下取到偶数。0 与负数一律退到 2。 */
internal fun evenFloor(value: Int): Int {
    if (value <= 2) return 2
    return value - (value % 2)
}

/**
 * 从各切片的探测结果里定画布。
 *
 * 优先取**面积最大的视频切片**（防止混入高分辨率静态图把整片视频无谓放大），
 * 纯图片工程则取最大静态图分辨率，再兜底 720p。
 */
internal fun canvasOf(shapes: List<SliceShape>): Canvas {
    val realVideos = shapes.filter { !it.isStill && it.hasVideo && it.width > 0 && it.height > 0 }
    val candidates = if (realVideos.isNotEmpty()) {
        realVideos
    } else {
        shapes.filter { it.hasVideo && it.width > 0 && it.height > 0 }
    }
    val base = candidates.maxByOrNull { it.width.toLong() * it.height } ?: return Canvas(1280, 720, 30.0)
    val fps = base.fps.takeIf { it in 1.0..120.0 }?.coerceIn(24.0, 60.0) ?: 30.0
    return Canvas(evenFloor(base.width), evenFloor(base.height), fps)
}

internal fun needsSilentAudio(slice: ExportSlice, shape: SliceShape?): Boolean {
    val hasAudio = shape?.hasAudio ?: false
    val effectiveVolume = sanitizeVolume(slice.volume)
    return slice.isStill || !hasAudio || slice.muted || effectiveVolume <= 0.001f
}

internal fun computeSilentAudioIndex(slices: List<ExportSlice>, shapes: List<SliceShape>): Map<Int, Int> {
    val result = LinkedHashMap<Int, Int>()
    for ((i, slice) in slices.withIndex()) {
        if (needsSilentAudio(slice, shapes.getOrNull(i))) {
            result[i] = slices.size + result.size
        }
    }
    return result
}

/**
 * 将 `[0.25, 4.0]` 倍速拆成合法的 `[0.5, 2.0]` `atempo` 级联滤镜列表。
 * 例如 `0.25 -> ["atempo=0.5", "atempo=0.5"]`，`4.0 -> ["atempo=2.0", "atempo=2.0"]`。
 */
internal fun atempoFiltersFor(speed: Float): List<String> {
    val target = sanitizeSpeed(speed).toDouble()
    if (kotlin.math.abs(target - 1.0) < 0.0005) return emptyList()
    val filters = ArrayList<String>(2)
    var remaining = target
    while (remaining > 2.0 + 1e-6) {
        filters += "atempo=2.0"
        remaining /= 2.0
    }
    while (remaining < 0.5 - 1e-6) {
        filters += "atempo=0.5"
        remaining /= 0.5
    }
    if (kotlin.math.abs(remaining - 1.0) >= 0.0005 || filters.isEmpty()) {
        filters += "atempo=${formatDecimalArg(remaining)}"
    }
    return filters
}

internal fun formatDecimalArg(value: Double): String {
    val raw = String.format(java.util.Locale.US, "%.4f", value).trimEnd('0')
    return if (raw.endsWith('.')) "${raw}0" else raw
}

/**
 * 生成 FFmpeg 参数。**纯函数**，不碰磁盘也不起进程 —— 于是「每个输入该带哪些参数」
 * 这件事能在 JVM 上钉住，而不是靠跑一遍半小时的导出去验。
 */
internal fun buildFilterGraph(
    plan: ExportPlan.Ready,
    shapes: List<SliceShape>,
    canvas: Canvas,
    silentAudioIndex: Map<Int, Int>,
): String {
    val filters = ArrayList<String>(plan.slices.size * 2 + 1)
    val concatInputs = StringBuilder()
    val w = canvas.width
    val h = canvas.height
    val fpsArg = formatFpsArg(canvas.fps)

    for ((i, slice) in plan.slices.withIndex()) {
        val speed = if (slice.isStill) 1f else sanitizeSpeed(slice.speed)
        val durArg = secondsOf(slice.durationMillis)
        val videoPts = if (kotlin.math.abs(speed - 1f) > 0.0005f) {
            "setpts=(PTS-STARTPTS)/${formatDecimalArg(speed.toDouble())}"
        } else {
            "setpts=PTS-STARTPTS"
        }
        val videoReverse = if (!slice.isStill && slice.reversed) "reverse," else ""
        filters += "[$i:v]$videoReverse$videoPts," +
            "scale=$w:$h:force_original_aspect_ratio=decrease," +
            "pad=$w:$h:(ow-iw)/2:(oh-ih)/2,setsar=1,fps=$fpsArg," +
            "format=yuv420p,trim=duration=$durArg,setpts=PTS-STARTPTS[v$i]"

        if (silentAudioIndex.containsKey(i)) {
            val audioInput = silentAudioIndex.getValue(i)
            filters += "[$audioInput:a]aresample=48000," +
                "aformat=sample_fmts=fltp:channel_layouts=stereo," +
                "asetpts=PTS-STARTPTS,apad,atrim=duration=$durArg,asetpts=PTS-STARTPTS[a$i]"
        } else {
            val vol = sanitizeVolume(slice.volume)
            val audioChain = ArrayList<String>(9)
            audioChain += "asetpts=PTS-STARTPTS"
            audioChain += "aresample=48000:async=1:first_pts=0"
            audioChain += "aformat=sample_fmts=fltp:channel_layouts=stereo"
            if (!slice.isStill && slice.reversed) {
                audioChain += "areverse"
            }
            audioChain += atempoFiltersFor(speed)
            if (kotlin.math.abs(vol - 1f) > 0.001f) {
                audioChain += "volume=${formatDecimalArg(vol.toDouble())}"
            }
            audioChain += "apad"
            audioChain += "atrim=duration=$durArg"
            audioChain += "asetpts=PTS-STARTPTS"
            filters += "[$i:a]${audioChain.joinToString(",")}[a$i]"
        }

        concatInputs.append("[v$i][a$i]")
    }
    filters += "${concatInputs}concat=n=${plan.slices.size}:v=1:a=1[vout][aout]"
    return filters.joinToString(";")
}

internal fun buildExportArgs(
    plan: ExportPlan.Ready,
    shapes: List<SliceShape>,
    canvas: Canvas,
    encoder: GpuEncoder,
    output: File,
    filterScriptFile: File? = null,
    subtitleFile: File? = null,
    subtitleMode: String = "none",
    overlayInputArgs: List<String> = emptyList(),
): List<String> {
    require(plan.slices.isNotEmpty()) { "空计划不该走到导出" }

    val args = mutableListOf("-y")
    val fpsArg = formatFpsArg(canvas.fps)

    // 1. 逐切片声明输入
    for (slice in plan.slices) {
        if (slice.isStill) {
            if (slice.file.extension.equals("gif", ignoreCase = true)) {
                // gif 解复用器不支持 -loop/-framerate，必须走 -stream_loop -1 -ignore_loop 0
                args += listOf(
                    "-stream_loop", "-1",
                    "-ignore_loop", "0",
                    "-t", secondsOf(slice.durationMillis),
                    "-i", slice.file.absolutePath,
                )
            } else {
                // image2 显式禁掉 pattern_type，避免含 % 的文件名被误判为序列模板
                args += listOf(
                    "-f", "image2",
                    "-pattern_type", "none",
                    "-loop", "1",
                    "-framerate", fpsArg,
                    "-t", secondsOf(slice.durationMillis),
                    "-i", slice.file.absolutePath,
                )
            }
        } else {
            args += listOf(
                "-ss", secondsOf(slice.inMillis),
                "-t", secondsOf(slice.sourceDurationMillis),
                "-i", slice.file.absolutePath,
            )
        }
    }

    // 2. 无音轨/静音切片各自补一个静音源，保证 concat 的音频路数对得上
    val silentAudioIndex = computeSilentAudioIndex(plan.slices, shapes)
    for ((i, slice) in plan.slices.withIndex()) {
        if (silentAudioIndex.containsKey(i)) {
            args += listOf(
                "-f", "lavfi",
                "-t", secondsOf(slice.durationMillis),
                "-i", "anullsrc=channel_layout=stereo:sample_rate=48000",
            )
        }
    }

    val soft = subtitleFile != null && subtitleMode == "soft"
    val burn = subtitleFile != null && subtitleMode == "burn"
    val subtitleInputIndex = plan.slices.size + silentAudioIndex.size
    if (soft) args += listOf("-i", subtitleFile!!.absolutePath)
    if (overlayInputArgs.isNotEmpty()) args += overlayInputArgs

    // 3. 归一化链 + concat（支持走脚本文件规避 Windows 32KB 命令行上限）
    if (filterScriptFile != null) {
        args += listOf("-filter_complex_script", filterScriptFile.absolutePath)
    } else {
        val graph = buildFilterGraph(plan, shapes, canvas, silentAudioIndex) +
            if (burn) ";[vout]subtitles=${FFmpegEngine.escapeFilterPath(subtitleFile!!)}[vsub]" else ""
        args += listOf("-filter_complex", graph)
    }
    args += listOf("-map", if (burn) "[vsub]" else "[vout]", "-map", "[aout]")
    if (soft) args += listOf("-map", "$subtitleInputIndex:s:0", "-c:s", "mov_text", "-metadata:s:s:0", "title=字幕")
    // 输出名字是 `xxx.mp4.tmp`，而 FFmpeg 只认**最后一个扩展名**：
    // `.tmp` 它不认识，于是报「Unable to choose an output format」并以 -22 退出。
    // 不能改成先写 `.mp4` 再改名 —— 那样半成品会被 `listFilms()` 当成成片列出来。
    args += listOf("-f", "mp4")
    args += encoder.encoderArgs()
    args += listOf("-pix_fmt", "yuv420p")
    args += listOf("-c:a", "aac", "-b:a", "192k", "-ar", "48000")
    args += listOf("-movflags", "+faststart")
    args += output.absolutePath
    return args
}

internal fun formatFpsArg(fps: Double): String =
    if (fps % 1.0 == 0.0) {
        fps.toInt().toString()
    } else {
        String.format(java.util.Locale.US, "%.3f", fps)
    }

/** 毫秒转成 ffmpeg 认的秒（三位小数，够到毫秒）。 */
internal fun secondsOf(millis: Long): String =
    String.format(java.util.Locale.US, "%.3f", millis / 1000.0)

/**
 * 把一份 [ExportPlan.Ready] 渲染成 `films/` 里的一个 mp4。
 *
 * ## 三条不变量
 *
 * 1. **失败、超时、取消，都不许在正式路径上留下文件。** 用户点开成片库看到的
 *    每一个文件都必须是能播的。
 * 2. **临时文件在 `finally` 里清掉。** 协程取消不会跳过 `finally`。
 * 3. **只写临时文件，写完校验过再改名顶上。** 顺序是承重的：先写正式路径再校验的话，
 *    「校验不过」这一步已经把假产物留在那儿了。
 *
 * 产物名用 `.mp4.tmp`：`listFilms()` 只认 `.mp4` 结尾，所以半成品**不会**出现在
 * 用户能点开的地方。
 */
object FilmExporter {

    private const val TAG = "FilmExporter"
    private const val TEMP_SUFFIX = ".tmp"
    private const val FILTER_SCRIPT_SUFFIX = ".filters.txt"
    internal const val CLIP_RECOVERY_MARKER = ".keep-for-recovery"
    private const val CLIP_TEMP_MAX_AGE = 24 * 60 * 60 * 1000L
    private val clipJobName = Regex("clip-[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")

    suspend fun export(
        plan: ExportPlan.Ready,
        output: File,
        ffmpegBin: String = FFmpegEngine.resolveFfmpegPath(),
        hardwareAcceleration: String = "auto",
        onProgress: (Float) -> Unit = {},
        subtitleMode: String = "soft",
        burnDanmakuFile: File? = null,
        burnDanmakuOverlay: DanmakuOverlaySpec? = null,
        subtitleStyle: SubtitleStyleConfig? = null,
        burnDanmaku: Boolean = false,
        danmakuStyle: DanmakuStyleConfig = DanmakuStyleConfig(),
        danmakuFilter: DanmakuFilterConfig? = null,
        onStage: (String) -> Unit = {},
        explicitSubtitles: List<com.liverec.desktop.translate.SubtitleCue>? = null,
    ): FilmOutcome = withContext(Dispatchers.IO) {
        if (plan.slices.isEmpty()) return@withContext FilmOutcome.Failed("这份剪辑没有可导出的画面")

        val danmakuSpec = burnDanmakuOverlay?.takeIf { it.hasSelectedDanmaku() }
        // 有结构化弹幕配置时按它筛选；旧 ASS 无法保证和本次图层开关一致。
        val legacyDanmakuAss = burnDanmakuFile.takeIf { burnDanmakuOverlay == null }
        // 计划已给出精确的文件与段内时间，不能在这里悄悄换成时间轴可能不同的源。
        if ((danmakuSpec != null || legacyDanmakuAss != null) &&
            plan.slices.any { !it.isStill && RecordingStorage.isBurnedVideo(it.file) }
        ) {
            return@withContext FilmOutcome.Failed("导出素材已压制弹幕，请改用未压制的源视频，避免重复叠加")
        }

        val outputDir = output.absoluteFile.parentFile
        outputDir?.mkdirs()
        if (outputDir != null) {
            checkDiskSpace(outputDir, plan.estimatedBytes)?.let { reason ->
                return@withContext FilmOutcome.Failed(reason)
            }
        }

        val nonce = java.util.UUID.randomUUID().toString().take(8)
        val tmp = File(outputDir, "${output.name}.$nonce$TEMP_SUFFIX")
        val filterFile = File(outputDir, "${output.name}.$nonce$FILTER_SCRIPT_SUFFIX")
        var subtitleFile: File? = null
        var styledAssFile: File? = null
        var generatedDanmakuFile: File? = null
        var pendingOverlayResources: DanmakuOverlayResourceOwner? = null
        // 上一次进程被杀之后留下的半截文件。**必须先删掉**：它接近成品大小，
        // 留着的话下面「报告成功但什么都没写」那一步会被它的大小骗过去
        tmp.delete()
        filterFile.delete()

        var loadedEmotes: LoadedSkiaEmotes? = null
        var loadedGiftIcons: LoadedSkiaEmotes? = null
        var loadedScAvatars: LoadedSkiaEmotes? = null
        var loadedChatAvatars: LoadedSkiaEmotes? = null
        var overlayRenderer: DanmakuOverlayRenderer? = null

        try {
            currentCoroutineContext().ensureActive()
            onStage("探测片段规格")
            val probeCache = HashMap<String, SliceShape>()
            val shapes = ArrayList<SliceShape>(plan.slices.size)
            for (slice in plan.slices) {
                currentCoroutineContext().ensureActive()
                val key = "${if (slice.isStill) "S" else "V"}:${slice.file.absolutePath}"
                val shape = probeCache[key] ?: probeSliceCancellable(slice, ffmpegBin).also { probeCache[key] = it }
                shapes += shape
            }
            currentCoroutineContext().ensureActive()
            val canvas = canvasOf(shapes)
            val silentAudioIndex = computeSilentAudioIndex(plan.slices, shapes)

            val cues = when {
                subtitleMode == "none" -> emptyList()
                explicitSubtitles != null -> explicitSubtitles
                else -> com.liverec.desktop.translate.mapSliceSubtitles(plan.slices, ffmpegBin = ffmpegBin)
            }

            if (burnDanmakuFile != null || burnDanmakuOverlay != null || burnDanmaku || (subtitleMode == "burn" && cues.isNotEmpty())) {
                onStage("准备弹幕/字幕烧录轨")
            }

            // 优先从结构化弹幕走 Skia 叠层；普通弹幕、礼物横幅和 SC 共用统一分流。
            // 统一在此处完成样式、显示开关及过滤解析，并将下游 spec.filter 清空杜绝二次过滤。
            val resolvedOverlaySpec: DanmakuOverlaySpec? = resolveFilmDanmakuOverlaySpec(
                burnDanmakuOverlay = burnDanmakuOverlay,
                burnDanmaku = burnDanmaku,
                burnDanmakuFile = burnDanmakuFile,
                slices = plan.slices,
                danmakuStyle = danmakuStyle,
                danmakuFilter = danmakuFilter,
                durationOf = { part -> MediaProbe.probe(part, ffmpegBin).durationMillis },
            )
            val reliableDimensions = shapes.any { it.hasVideo && it.width > 0 && it.height > 0 }
            val burnStrategy = resolvedOverlaySpec?.let {
                com.liverec.desktop.postprocess.DanmakuBurnWorker.resolveBurnStrategy(
                    spec = it,
                    reliableDimensions = reliableDimensions,
                    totalDurationMillis = plan.filmMillis,
                )
            } ?: com.liverec.desktop.postprocess.DanmakuBurnStrategy.SKIP
            val useSkiaDanmakuOverlay = burnStrategy == com.liverec.desktop.postprocess.DanmakuBurnStrategy.SKIA

            val effectiveDanmakuFile: File? = when {
                useSkiaDanmakuOverlay -> null
                resolvedOverlaySpec != null -> {
                    val spec = resolvedOverlaySpec
                    File.createTempFile("liverec-film-danmaku-", ".ass").also { file ->
                        generatedDanmakuFile = file
                        file.writeText(
                            DanmakuExport.toCombinedAss(
                                items = spec.resolvedItems(),
                                width = canvas.width,
                                height = canvas.height,
                                title = output.nameWithoutExtension,
                                includeNormal = spec.effectiveIncludeNormal,
                                includeSuperChat = spec.effectiveIncludeSuperChat,
                                style = spec.effectiveStyle,
                                includeGiftBanners = spec.effectiveIncludeGiftBanners,
                                sessionPlatform = spec.sessionPlatform,
                                filter = null,
                            ),
                            Charsets.UTF_8,
                        )
                    }
                }
                else -> legacyDanmakuAss
            }

            val softSubtitle = cues.isNotEmpty() && subtitleMode == "soft"
            val overlayInputIndex = plan.slices.size + silentAudioIndex.size + (if (softSubtitle) 1 else 0)

            var filterGraph = buildFilterGraph(plan, shapes, canvas, silentAudioIndex)
            if (useSkiaDanmakuOverlay) {
                filterGraph = filterGraph.replace("[vout][aout]", "[vbase][aout]") +
                    ";[vbase][$overlayInputIndex:v]overlay=0:0:format=auto:alpha=premultiplied:eof_action=pass[vout]"
            } else if (effectiveDanmakuFile != null) {
                filterGraph = filterGraph.replace("[vout][aout]", "[vbase][aout]") +
                    ";[vbase]${FFmpegEngine.assFilterFor(effectiveDanmakuFile)}[vout]"
            }

            val activeSubtitle: File? = when {
                cues.isEmpty() -> null
                subtitleMode == "soft" -> File.createTempFile("liverec-film-subtitles-", ".srt").also { file ->
                    subtitleFile = file
                    file.writeText(com.liverec.desktop.translate.formatSrt(cues), Charsets.UTF_8)
                }
                subtitleMode == "burn" && subtitleStyle != null -> {
                    val assFile = File.createTempFile("liverec-film-subtitles-styled-", ".ass").also {
                        styledAssFile = it
                    }
                    assFile.writeText(
                        com.liverec.desktop.translate.formatStyledSubtitleAss(cues, canvas.width, canvas.height, subtitleStyle),
                        Charsets.UTF_8,
                    )
                    filterGraph += ";[vout]${FFmpegEngine.assFilterFor(assFile)}[vsub]"
                    assFile
                }
                subtitleMode == "burn" -> {
                    val srtFile = File.createTempFile("liverec-film-subtitles-", ".srt").also {
                        subtitleFile = it
                    }
                    srtFile.writeText(com.liverec.desktop.translate.formatSrt(cues), Charsets.UTF_8)
                    filterGraph += ";[vout]subtitles=${FFmpegEngine.escapeFilterPath(srtFile)}[vsub]"
                    srtFile
                }
                else -> null
            }

            filterFile.writeText(filterGraph, Charsets.UTF_8)

            val primary = when (hardwareAcceleration.lowercase()) {
                "nvenc" -> GpuEncoder.NVENC
                "qsv" -> GpuEncoder.QSV
                "amf" -> GpuEncoder.AMF
                "none" -> GpuEncoder.CPU
                else -> FFmpegEngine.detectEncoder(ffmpegBin)
            }
            val encodersToTry = if (primary != GpuEncoder.CPU) listOf(primary, GpuEncoder.CPU) else listOf(primary)

            AppLog.i(
                TAG,
                "开始导出成片：${plan.slices.size} 段，画布 ${canvas.width}x${canvas.height}@${formatFpsArg(canvas.fps)}fps，" +
                    "首选编码器 ${primary.displayName}${if (useSkiaDanmakuOverlay) "（含 Skia 弹幕叠层）" else ""}",
            )

            val timeout = timeoutFor(plan.filmMillis)
            val runtimeNotes = plan.notes.toMutableList()
            var fellBackFrom: GpuEncoder? = null
            var lastErrorSummary: String? = null

            for ((attemptIndex, encoder) in encodersToTry.withIndex()) {
                currentCoroutineContext().ensureActive()
                if (attemptIndex > 0) {
                    onProgress(0f)
                    onStage("${fellBackFrom?.displayName ?: "硬件编码"} 不可用，切换 ${encoder.displayName} 重试")
                } else {
                    onStage("使用 ${encoder.displayName} 编码导出")
                }
                val overlaySession = if (useSkiaDanmakuOverlay) {
                    val spec = checkNotNull(resolvedOverlaySpec)
                    // 每轮资源由本轮推流线程关闭；降级重试须重新预载，不能复用已释放的图片。
                    if (spec.hasAnyEmotes()) {
                        loadedEmotes = EmoteImages.preloadSkia(
                            spec.resolvedItems().filter { it.isScrollingDanmaku(spec.sessionPlatform) },
                        )
                    }
                    if (spec.hasAnyGiftBanners()) {
                        runInterruptible(Dispatchers.IO) {
                            loadedGiftIcons = EmoteImages.preloadSkiaUrls(
                                GiftBannerLogic.iconUrlsOf(spec.resolvedItems(), spec.sessionPlatform),
                            )
                        }
                    }
                    if (spec.effectiveIncludeSuperChat) {
                        val scAvatarUrls = EmoteImages.avatarUrlsOf(
                            spec.resolvedItems().filter { it.kind == DanmakuKind.SUPER_CHAT && !it.text.isNullOrBlank() },
                        )
                        if (scAvatarUrls.isNotEmpty()) {
                            runInterruptible(Dispatchers.IO) {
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
                    val emoteImages = loadedEmotes?.images.orEmpty()
                    val giftIcons = loadedGiftIcons?.images.orEmpty()
                    val renderer = DanmakuOverlayRenderer(
                        videoWidth = canvas.width,
                        videoHeight = canvas.height,
                        items = spec.resolvedItems(),
                        emoteImages = emoteImages,
                        includeNormal = spec.effectiveIncludeNormal,
                        includeSuperChat = spec.effectiveIncludeSuperChat,
                        style = spec.effectiveStyle,
                        includeGiftBanners = spec.effectiveIncludeGiftBanners,
                        sessionPlatform = spec.sessionPlatform,
                        giftIcons = giftIcons,
                        scAvatars = loadedScAvatars?.images.orEmpty(),
                        preloadMissingScAvatars = false,
                        chatAvatars = loadedChatAvatars?.images.orEmpty(),
                    )
                    overlayRenderer = renderer
                    val resources = DanmakuOverlayResourceOwner(
                        listOfNotNull(renderer, loadedEmotes, loadedGiftIcons, loadedScAvatars, loadedChatAvatars),
                    )
                    pendingOverlayResources = resources
                    overlayRenderer = null
                    loadedEmotes = null
                    loadedGiftIcons = null
                    loadedScAvatars = null
                    loadedChatAvatars = null
                    if (emoteImages.isNotEmpty()) {
                        AppLog.i(TAG, "表情诊断（切片/剪辑压制）：${renderer.emoteStatsReport(emoteImages.size)}")
                    }
                    val session = DanmakuOverlayStreamSession(renderer, plan.filmMillis, canvas.fps, resources)
                    // 线程启动成功后，renderer、表情图、礼物图和 SC 头像均由推流线程释放。
                    pendingOverlayResources = null
                    session
                } else {
                    null
                }
                var abortRetryOnStuckWorker = false
                val okOrTimeout = try {
                    coroutineScope {
                        var attemptDone = false
                        val cancelWatch = overlaySession?.let { s ->
                            launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                                try {
                                    awaitCancellation()
                                } finally {
                                    if (!attemptDone) s.requestStop()
                                }
                            }
                        }
                        try {
                            val args = buildExportArgs(
                                plan = plan,
                                shapes = shapes,
                                canvas = canvas,
                                encoder = encoder,
                                output = tmp,
                                filterScriptFile = filterFile,
                                subtitleFile = activeSubtitle,
                                subtitleMode = subtitleMode,
                                overlayInputArgs = overlaySession?.inputArgs.orEmpty(),
                            )
                            withTimeoutOrNull(timeout) {
                                FFmpegEngine.execute(
                                    args = args,
                                    ffmpegBin = ffmpegBin,
                                    totalDurationMillis = plan.filmMillis,
                                    onProgress = { p -> onProgress(p.percentage) },
                                    onStderrTail = { tail -> lastErrorSummary = summarizeFfmpegError(tail) },
                                )
                            }
                        } finally {
                            attemptDone = true
                            cancelWatch?.cancel()
                        }
                    }
                } finally {
                    if (overlaySession != null && !overlaySession.closeAndAwait(5_000L)) {
                        AppLog.w(TAG, "切片弹幕叠层推流线程超时未退出，中止重试以保护 Skia 资源")
                        abortRetryOnStuckWorker = true
                        // 推流线程仍持有资源所有权，会在自身 finally 中释放 renderer、表情图、礼物图和 SC 头像。
                    }
                }
                if (okOrTimeout == null) {
                    tmp.delete()
                    AppLog.w(TAG, "编码器 ${encoder.displayName} 导出超时（${timeout / 60_000} 分钟），停止重试")
                    return@withContext FilmOutcome.Failed("导出超时：任务运行超过 ${timeout / 60_000} 分钟")
                }

                val streamErr = overlaySession?.streamFailure
                val exportOk = if (okOrTimeout && streamErr != null) {
                    AppLog.w(TAG, "切片弹幕叠层推流存在异常，拒绝产出缺弹幕成片：${streamErr.message}")
                    false
                } else {
                    okOrTimeout && !abortRetryOnStuckWorker
                }

                if (exportOk && tmp.exists() && tmp.length() > 0L) {
                    currentCoroutineContext().ensureActive()
                    return@withContext withContext(kotlinx.coroutines.NonCancellable) {
                        promote(tmp, output)?.let { return@withContext it }
                        fellBackFrom?.let { failedHw ->
                            runtimeNotes += "${failedHw.displayName} 编码失败，已自动切回 CPU 编码"
                        }
                        // 硬压制模式已将字幕烧进视频像素，绝不额外写同名 .srt（否则播放器会自动外挂导致双层重影）
                        if (cues.isNotEmpty() && subtitleMode != "burn") {
                            try {
                                AtomicFiles.writeTextAtomic(
                                    File(outputDir, output.nameWithoutExtension + ".srt"),
                                    com.liverec.desktop.translate.formatSrt(cues),
                                )
                            } catch (e: Exception) {
                                runtimeNotes += "视频已导出，外挂字幕写入失败：${e.message}"
                                return@withContext FilmOutcome.Done(output, output.length(), plan.filmMillis, runtimeNotes)
                            }
                        }
                        AppLog.i(TAG, "成片导出完成：${output.name}（${RecordingStorageSize.of(output.length())}）")
                        FilmOutcome.Done(output, output.length(), plan.filmMillis, runtimeNotes)
                    }
                }
                if (encoder != GpuEncoder.CPU) {
                    fellBackFrom = encoder
                }
                val detailLog = lastErrorSummary?.let { "：$it" }.orEmpty()
                AppLog.w(TAG, "编码器 ${encoder.displayName} 导出失败$detailLog${if (abortRetryOnStuckWorker) "，停止重试" else "，尝试降级"}")
                tmp.delete()
                if (abortRetryOnStuckWorker) break
            }
            val detail = lastErrorSummary?.takeIf { it.isNotBlank() }?.let { "（$it）" }.orEmpty()
            return@withContext FilmOutcome.Failed("导出失败：所有编码通道都没能产出可用的文件$detail")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.e(TAG, "导出成片异常：${e.message}", e)
            return@withContext FilmOutcome.Failed(e.message ?: "未知异常")
        } finally {
            try {
                pendingOverlayResources?.close()
            } catch (t: Throwable) {
                AppLog.w(TAG, "弹幕叠层资源清理失败：${t.message}", t)
            }
            try {
                overlayRenderer?.close()
            } catch (t: Throwable) {
                AppLog.w(TAG, "弹幕渲染器清理失败：${t.message}", t)
            }
            try {
                loadedEmotes?.close()
            } catch (t: Throwable) {
                AppLog.w(TAG, "弹幕表情图清理失败：${t.message}", t)
            }
            try {
                loadedGiftIcons?.close()
            } catch (t: Throwable) {
                AppLog.w(TAG, "礼物图标清理失败：${t.message}", t)
            }
            try {
                loadedScAvatars?.close()
            } catch (t: Throwable) {
                AppLog.w(TAG, "SC 头像清理失败：${t.message}", t)
            }
            try {
                loadedChatAvatars?.close()
            } catch (t: Throwable) {
                AppLog.w(TAG, "聊天流头像清理失败：${t.message}", t)
            }
            // 成功时它已经被改名走了（不存在）；失败、超时、取消都靠这里收尾。
            if (tmp.exists()) tmp.delete()
            if (filterFile.exists()) filterFile.delete()
            subtitleFile?.delete()
            styledAssFile?.delete()
            generatedDanmakuFile?.delete()
        }
    }

    /**
     * 统一解析导出用弹幕规格并仅执行一次过滤，确保 Skia 叠层与 ASS 回退路径均与预览 1:1 对齐且绝不二次过滤。
     */
    internal fun resolveFilmDanmakuOverlaySpec(
        burnDanmakuOverlay: DanmakuOverlaySpec?,
        burnDanmaku: Boolean,
        burnDanmakuFile: File?,
        slices: List<ExportSlice>,
        danmakuStyle: DanmakuStyleConfig,
        danmakuFilter: DanmakuFilterConfig?,
        durationOf: (File) -> Long,
        sessionDirOf: (File) -> File? = ::defaultDanmakuSessionDirOf,
        reader: (File) -> List<com.liverec.desktop.danmaku.DanmakuItem> = { dir ->
            if (com.liverec.desktop.danmaku.DanmakuStore.hasDanmaku(dir)) {
                com.liverec.desktop.danmaku.DanmakuStore.read(dir)
            } else {
                emptyList()
            }
        },
    ): DanmakuOverlaySpec? {
        if (burnDanmakuOverlay != null) {
            val cleanStyle = burnDanmakuOverlay.effectiveStyle
            val incNormal = burnDanmakuOverlay.effectiveIncludeNormal
            val incSc = burnDanmakuOverlay.effectiveIncludeSuperChat
            val incGift = burnDanmakuOverlay.effectiveIncludeGiftBanners
            if (!incNormal && !incSc && !incGift) return null
            // 合并有结构化快照自带规则时以它为准，否则继承 master 的导出过滤配置，只过滤一次。
            val effectiveFilter = burnDanmakuOverlay.filter ?: danmakuFilter
            val resolvedItems = effectiveFilter?.let { DanmakuFilter.apply(burnDanmakuOverlay.items, it) }
                ?: burnDanmakuOverlay.items
            if (resolvedItems.isEmpty()) return null
            return DanmakuOverlaySpec(
                items = resolvedItems,
                includeNormal = incNormal,
                includeSuperChat = incSc,
                style = cleanStyle,
                filter = null,
                includeGiftBanners = incGift,
                sessionPlatform = burnDanmakuOverlay.sessionPlatform,
            )
        }
        if (burnDanmaku && burnDanmakuFile == null) {
            val cleanStyle = danmakuStyle.sanitized()
            if (!cleanStyle.showNormal && !cleanStyle.showSuperChat) return null
            val projected = projectSliceDanmakuItems(
                slices = slices,
                sessionDirOf = sessionDirOf,
                reader = reader,
                durationOf = durationOf,
                includeNormal = cleanStyle.showNormal,
                includeSuperChat = cleanStyle.showSuperChat,
                style = cleanStyle,
                filter = danmakuFilter,
            )
            if (projected.isEmpty()) return null
            return DanmakuOverlaySpec(
                items = projected,
                includeNormal = cleanStyle.showNormal,
                includeSuperChat = cleanStyle.showSuperChat,
                style = cleanStyle,
                filter = null,
            )
        }
        return null
    }

    /** 开工前检查目标分区可用空间，避免重编码 99% 时才因磁盘满失败。 */
    internal fun checkDiskSpace(dir: File, estimatedBytes: Long): String? {
        if (estimatedBytes <= 0L) return null
        val usable = dir.usableSpace
        if (usable <= 0L) return null
        if (usable < estimatedBytes) {
            return "目标磁盘可用空间不足（预计需要 ${RecordingStorageSize.of(estimatedBytes)}，当前仅剩 ${RecordingStorageSize.of(usable)}）"
        }
        return null
    }

    /** 从 FFmpeg 尾部 stderr 提炼最具指向性的错误摘要供日志与 UI 展示。 */
    internal fun summarizeFfmpegError(tail: List<String>): String? {
        if (tail.isEmpty()) return null
        val specific = tail.asReversed().firstOrNull { line ->
            val lower = line.lowercase()
            line.isNotBlank() &&
                !lower.startsWith("conversion failed") &&
                !lower.startsWith("error opening output") &&
                !lower.startsWith("last message repeated")
        } ?: tail.lastOrNull { it.isNotBlank() }
        return specific?.trim()?.take(140)
    }

    /**
     * 把临时文件顶上正式位置。
     *
     * **绝不覆盖已有的成片**，统一走 `AtomicFiles.promoteTemp(..., replaceExisting = false)`，
     * 避免 Windows NTFS 下 `ATOMIC_MOVE` 静默覆盖同名文件。
     */
    private fun promote(tmp: File, output: File): FilmOutcome.Failed? {
        if (output.exists()) return FilmOutcome.Failed("同名成片已存在，请重试")
        if (AtomicFiles.promoteTemp(tmp, output, replaceExisting = false)) return null
        return if (output.exists()) {
            FilmOutcome.Failed("同名成片已存在，请重试")
        } else {
            FilmOutcome.Failed("导出完成了，但没能写入 ${output.name}")
        }
    }

    private suspend fun probeSliceCancellable(slice: ExportSlice, ffmpegBin: String): SliceShape {
        if (slice.isStill) {
            val dims = MediaProbe.probeImageDimensions(slice.file, ffmpegBin)
            return SliceShape(
                width = dims?.first ?: 0,
                height = dims?.second ?: 0,
                fps = 30.0,
                hasVideo = true,
                hasAudio = false,
                isStill = true,
            )
        }
        val info: MediaInfo = MediaProbe.probeCancellable(slice.file, ffmpegBin)
        return SliceShape(
            width = info.width,
            height = info.height,
            fps = info.fps,
            hasVideo = info.hasVideo,
            hasAudio = info.hasAudio,
            isStill = false,
        )
    }

    /**
     * 导出超时预算。
     *
     * 成片导出是**全片重编码**，给它 6 倍实时 + 10 分钟下限：一段 10 分钟的成片
     * 至少能跑 60 分钟。这个数字比「乐观」宽松得多，是因为超时的代价（用户等了
     * 半小时的东西被丢掉）远大于多等一会儿。
     */
    internal fun timeoutFor(filmMillis: Long): Long =
        (filmMillis * 6L).coerceAtLeast(10L * 60_000L)

    /**
     * 清掉成片库里上次没导完的中间文件。启动时跑一次。
     *
     * 这个函数存在的理由只有一个：**进程被杀**。`export` 自己开工前删一次、
     * `finally` 里再删一次，但被杀的那一次谁都跑不到。留下的残骸接近成品大小，
     * 而它**不在成片库里**（`listFilms` 只认 `.mp4` 结尾），也永远不会被复用。
     *
     * 同时回收私有切片临时树中的过期任务，保留活跃任务和待恢复的归档。
     *
     * @return 释放的字节数
     */
    fun sweepFilms(filmsDir: File, isOutputBusy: (File) -> Boolean = { false }): Long {
        if (!filmsDir.exists()) return 0L
        return try {
            var freed = 0L
            val staleArtifactPattern = Regex("""^(.+\.mp4)(?:\.[0-9a-f]{8})?(\.tmp|\.filters\.txt)$""", RegexOption.IGNORE_CASE)
            filmsDir.listFiles()
                ?.mapNotNull { file ->
                    if (!file.isFile) return@mapNotNull null
                    val match = staleArtifactPattern.matchEntire(file.name) ?: return@mapNotNull null
                    file to File(filmsDir, match.groupValues[1])
                }
                ?.forEach { (file, target) ->
                    if (isOutputBusy(target)) return@forEach
                    val size = file.length()
                    if (file.delete()) {
                        freed += size
                        AppLog.i(TAG, "清掉没导完的成片残留 ${file.name}")
                    } else {
                        AppLog.w(TAG, "成片残留删不掉：${file.absolutePath}")
                    }
                }
            freed + sweepClipTemps(filmsDir)
        } catch (e: Exception) {
            AppLog.e(TAG, "清理成片残留失败：${e.message}", e)
            0L
        }
    }

    internal fun sweepClipTemps(
        exportRoot: File,
        nowMillis: Long = System.currentTimeMillis(),
        isJobActive: (String) -> Boolean = EditingExportController::isJobActive,
    ): Long {
        val root = File(exportRoot, ".clip-tmp")
        fun plainDir(dir: File): Boolean = runCatching {
            val attrs = Files.readAttributes(dir.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            attrs.isDirectory && !attrs.isOther && !attrs.isSymbolicLink && dir.canonicalFile == File(dir.parentFile.canonicalFile, dir.name)
        }.getOrDefault(false)
        if (!plainDir(root)) return 0L
        val prefix = root.canonicalPath + File.separator
        val cutoff = nowMillis - CLIP_TEMP_MAX_AGE
        var freed = 0L
        root.listFiles()?.forEach { dir ->
            if (!clipJobName.matches(dir.name) || !plainDir(dir) || isJobActive(dir.name)) return@forEach
            if (dir.lastModified() !in 1L..cutoff ||
                !Files.notExists(File(dir, CLIP_RECOVERY_MARKER).toPath(), LinkOption.NOFOLLOW_LINKS)) return@forEach
            val entries = dir.listFiles() ?: return@forEach
            if (entries.any { it.lastModified() > cutoff }) return@forEach
            val lease = MediaPathLeases.tryAcquire(MediaPathLeases.Kind.EXCLUSIVE, listOf(dir)) ?: return@forEach
            val bytes = lease.use {
                if (isJobActive(dir.name) || !Files.notExists(File(dir, CLIP_RECOVERY_MARKER).toPath(), LinkOption.NOFOLLOW_LINKS)) {
                    return@forEach
                }
                RecordingCleaner.safeDeleteDirectory(dir, prefix)
            }
            if (bytes >= 0L) freed += bytes else AppLog.w(TAG, "未能清完过期切片目录：${dir.absolutePath}")
        }
        root.delete() // 非空时不删除
        return freed
    }
}

/** 避免为了一个大小格式化去依赖 recorder 包；只在这里用一次。 */
private object RecordingStorageSize {
    fun of(bytes: Long): String = when {
        bytes >= 1024L * 1024 * 1024 -> String.format(java.util.Locale.US, "%.2f GB", bytes / 1024.0 / 1024 / 1024)
        bytes >= 1024L * 1024 -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1024.0 / 1024)
        bytes >= 1024 -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}

/** 供 UI 提示用：这份配置是不是明确指定了某个硬件编码器。 */
internal fun hwPreferenceOf(config: MonitorConfig): String = config.hardwareAcceleration

/**
 * 抽取单个视频源在 [localMillis] 时刻的单帧 PNG，供时间线「定格」功能生成静止帧素材。
 */
internal suspend fun extractVideoFramePng(
    ffmpegPath: String,
    file: File,
    localMillis: Long,
    outputFile: File,
): Boolean = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    if (!file.isFile) return@withContext false
    outputFile.parentFile?.mkdirs()
    val tmp = File(outputFile.parentFile, "${outputFile.name}.part")
    tmp.delete()
    val cmd = listOf(
        ffmpegPath,
        "-y",
        "-ss", secondsOf(localMillis.coerceAtLeast(0L)),
        "-i", file.absolutePath,
        "-frames:v", "1",
        "-c:v", "png",
        "-f", "image2",
        tmp.absolutePath,
    )
    var process: Process? = null
    try {
        process = ProcessBuilder(cmd)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .start()
        val deadlineNanos = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(15L)
        while (!process.waitFor(100L, java.util.concurrent.TimeUnit.MILLISECONDS)) {
            currentCoroutineContext().ensureActive()
            if (System.nanoTime() >= deadlineNanos) {
                process.destroyForcibly()
                tmp.delete()
                return@withContext false
            }
        }
        val exit = process.exitValue()
        if (exit == 0 && tmp.isFile && tmp.length() > 0L) {
            if (outputFile.exists()) outputFile.delete()
            if (tmp.renameTo(outputFile)) return@withContext true
            tmp.copyTo(outputFile, overwrite = true)
            tmp.delete()
            return@withContext outputFile.isFile && outputFile.length() > 0L
        }
        tmp.delete()
        false
    } catch (c: kotlin.coroutines.cancellation.CancellationException) {
        tmp.delete()
        throw c
    } catch (_: Exception) {
        tmp.delete()
        false
    } finally {
        process?.destroyForcibly()
    }
}
