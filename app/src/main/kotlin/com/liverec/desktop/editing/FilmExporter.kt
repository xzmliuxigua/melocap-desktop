package com.liverec.desktop.editing

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.player.MediaInfo
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.postprocess.GpuEncoder
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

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
 * 取**面积最大的那个有画面的切片**，而不是第一个 —— 第一个可能是用户随手加的
 * 一张低分辨率表情包，用它的尺寸当画布会把后面 1080p 的素材全部糊掉。
 */
internal fun canvasOf(shapes: List<SliceShape>): Canvas {
    val videos = shapes.filter { it.hasVideo && it.width > 0 && it.height > 0 }
    val base = videos.maxByOrNull { it.width.toLong() * it.height } ?: return Canvas(1280, 720, 30.0)
    val fps = base.fps.takeIf { it in 1.0..120.0 }?.coerceIn(24.0, 60.0) ?: 30.0
    return Canvas(evenFloor(base.width), evenFloor(base.height), fps)
}

/**
 * 生成 FFmpeg 参数。**纯函数**，不碰磁盘也不起进程 —— 于是「每个输入该带哪些参数」
 * 这件事能在 JVM 上钉住，而不是靠跑一遍半小时的导出去验。
 *
 * ## 输入侧 `-ss` 而不是 filter 里的 `trim`
 *
 * `-ss` 放在 `-i` 之前是**解复用器级**的快进：ffmpeg 直接跳到目标位置附近的关键帧，
 * 然后靠默认开启的 `accurate_seek` 解码到精确那一帧。而 `trim=` 在滤镜里，
 * 意味着**从第 0 秒开始解码**——一场 3 小时的录制从第 2 小时剪，先解 2 小时。
 *
 * ## 每一路都要走完整的归一化链
 *
 * `concat` 滤镜对输入的尺寸、帧率、SAR、像素格式、采样率**全部**敏感，任何一项
 * 不一致都会直接失败。所以即便是同一场录制切出来的两段，也要各自过一遍 scale/pad。
 *
 * ## 没有音轨的输入要补一个 `anullsrc`
 *
 * `concat=v=1:a=1` 要求每一路都有音频流。图片、纯视频文件都没有 —— 不补的话
 * 报的是 `Stream specifier ':a' ... matches no streams`，听起来像滤镜语法错。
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
        filters += "[$i:v]scale=$w:$h:force_original_aspect_ratio=decrease," +
            "pad=$w:$h:(ow-iw)/2:(oh-ih)/2,setsar=1,fps=$fpsArg," +
            "format=yuv420p,setpts=PTS-STARTPTS[v$i]"

        val audioInput = if (silentAudioIndex.containsKey(i)) silentAudioIndex.getValue(i) else i
        filters += "[$audioInput:a]aresample=48000," +
            "aformat=sample_fmts=fltp:channel_layouts=stereo," +
            "apad,atrim=0:${secondsOf(slice.durationMillis)},asetpts=PTS-STARTPTS[a$i]"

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
): List<String> {
    require(plan.slices.isNotEmpty()) { "空计划不该走到导出" }

    val args = mutableListOf("-y")
    val fpsArg = formatFpsArg(canvas.fps)

    // 1. 逐切片声明输入
    for (slice in plan.slices) {
        if (slice.isStill) {
            // image2 的选项必须写在 -i 之前
            args += listOf(
                "-loop", "1",
                "-framerate", fpsArg,
                "-t", secondsOf(slice.durationMillis),
                "-i", slice.file.absolutePath,
            )
        } else {
            args += listOf(
                "-ss", secondsOf(slice.inMillis),
                "-t", secondsOf(slice.durationMillis),
                "-i", slice.file.absolutePath,
            )
        }
    }

    // 2. 无音轨的切片各自补一个静音源，保证 concat 的音频路数对得上
    val silentAudioIndex = HashMap<Int, Int>()
    for ((i, slice) in plan.slices.withIndex()) {
        val hasAudio = shapes.getOrNull(i)?.hasAudio ?: false
        if (!hasAudio || slice.isStill) {
            silentAudioIndex[i] = plan.slices.size + silentAudioIndex.size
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

    suspend fun export(
        plan: ExportPlan.Ready,
        output: File,
        ffmpegBin: String = FFmpegEngine.resolveFfmpegPath(),
        hardwareAcceleration: String = "auto",
        onProgress: (Float) -> Unit = {},
        subtitleMode: String = "soft",
        burnDanmakuFile: File? = null,
        subtitleStyle: SubtitleStyleConfig? = null,
    ): FilmOutcome {
        if (plan.slices.isEmpty()) return FilmOutcome.Failed("这份剪辑没有可导出的画面")

        output.parentFile?.mkdirs()
        val tmp = File(output.parentFile, output.name + TEMP_SUFFIX)
        val filterFile = File(output.parentFile, output.name + FILTER_SCRIPT_SUFFIX)
        val subtitleFile = File.createTempFile("liverec-film-subtitles-", ".srt")
        var styledAssFile: File? = null
        // 上一次进程被杀之后留下的半截文件。**必须先删掉**：它接近成品大小，
        // 留着的话下面「报告成功但什么都没写」那一步会被它的大小骗过去
        tmp.delete()
        filterFile.delete()

        try {
            val shapes = plan.slices.map { probeSlice(it, ffmpegBin) }
            val canvas = canvasOf(shapes)
            val silentAudioIndex = HashMap<Int, Int>()
            for ((i, slice) in plan.slices.withIndex()) {
                val hasAudio = shapes.getOrNull(i)?.hasAudio ?: false
                if (!hasAudio || slice.isStill) {
                    silentAudioIndex[i] = plan.slices.size + silentAudioIndex.size
                }
            }
            val cues = if (subtitleMode != "none") com.liverec.desktop.translate.mapSliceSubtitles(plan.slices) else emptyList()
            val activeSubtitle = subtitleFile.takeIf { cues.isNotEmpty() }
            if (activeSubtitle != null) subtitleFile.writeText(com.liverec.desktop.translate.formatSrt(cues), Charsets.UTF_8)
            var filterGraph = buildFilterGraph(plan, shapes, canvas, silentAudioIndex)
            if (burnDanmakuFile != null) {
                filterGraph = filterGraph.replace("[vout][aout]", "[vbase][aout]") +
                    ";[vbase]${FFmpegEngine.assFilterFor(burnDanmakuFile)}[vout]"
            }
            if (activeSubtitle != null && subtitleMode == "burn") {
                val burnFilter = if (subtitleStyle != null) {
                    val assFile = File.createTempFile("liverec-film-subtitles-styled-", ".ass")
                    assFile.writeText(
                        com.liverec.desktop.translate.formatStyledSubtitleAss(cues, canvas.width, canvas.height, subtitleStyle),
                        Charsets.UTF_8,
                    )
                    styledAssFile = assFile
                    FFmpegEngine.assFilterFor(assFile)
                } else {
                    "subtitles=${FFmpegEngine.escapeFilterPath(subtitleFile)}"
                }
                filterGraph += ";[vout]$burnFilter[vsub]"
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
                    "首选编码器 ${primary.displayName}",
            )

            val timeout = timeoutFor(plan.filmMillis)
            for (encoder in encodersToTry) {
                val args = buildExportArgs(plan, shapes, canvas, encoder, tmp, filterFile, activeSubtitle, subtitleMode)
                val okOrTimeout = withTimeoutOrNull(timeout) {
                    FFmpegEngine.execute(
                        args = args,
                        ffmpegBin = ffmpegBin,
                        totalDurationMillis = plan.filmMillis,
                        onProgress = { p -> onProgress(p.percentage) },
                    )
                }
                if (okOrTimeout == null) {
                    tmp.delete()
                    AppLog.w(TAG, "编码器 ${encoder.displayName} 导出超时（${timeout / 60_000} 分钟），停止重试")
                    return FilmOutcome.Failed("导出超时：任务运行超过 ${timeout / 60_000} 分钟")
                }

                if (okOrTimeout && tmp.exists() && tmp.length() > 0L) {
                    promote(tmp, output)?.let { return it }
                    if (cues.isNotEmpty()) {
                        try {
                            com.liverec.desktop.core.AtomicFiles.writeTextAtomic(File(output.parentFile, output.nameWithoutExtension + ".srt"), com.liverec.desktop.translate.formatSrt(cues))
                        } catch (e: Exception) {
                            return FilmOutcome.Done(output, output.length(), plan.filmMillis, plan.notes + "视频已导出，外挂字幕写入失败：${e.message}")
                        }
                    }
                    AppLog.i(TAG, "成片导出完成：${output.name}（${RecordingStorageSize.of(output.length())}）")
                    return FilmOutcome.Done(output, output.length(), plan.filmMillis, plan.notes)
                }
                AppLog.w(TAG, "编码器 ${encoder.displayName} 导出失败，尝试降级")
                tmp.delete()
            }
            return FilmOutcome.Failed("导出失败：所有编码通道都没能产出可用的文件")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.e(TAG, "导出成片异常：${e.message}", e)
            return FilmOutcome.Failed(e.message ?: "未知异常")
        } finally {
            // 成功时它已经被改名走了（不存在）；失败、超时、取消都靠这一句收尾
            if (tmp.exists()) tmp.delete()
            if (filterFile.exists()) filterFile.delete()
            subtitleFile.delete()
            styledAssFile?.delete()
        }
    }

    /**
     * 把临时文件顶上正式位置。
     *
     * **绝不先删已有的成片**。以前这里是 `renameTo` 失败就无条件
     * `output.delete()`，于是命名碰巧撞上另一份正在写的成片时，把人家的删了。
     * 现在目标已存在就直接报错——调用方会重试一个新名字。
     */
    private fun promote(tmp: File, output: File): FilmOutcome.Failed? {
        if (output.exists()) return FilmOutcome.Failed("同名成片已存在，请重试")
        if (tmp.renameTo(output)) return null
        // Windows 上 renameTo 在跨卷或某些状态下会失败。ATOMIC_MOVE 不支持时退回普通 move
        return try {
            java.nio.file.Files.move(
                tmp.toPath(),
                output.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            )
            null
        } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
            runCatching {
                java.nio.file.Files.move(tmp.toPath(), output.toPath())
                null
            }.getOrElse { FilmOutcome.Failed("导出完成了，但没能写入 ${output.name}") }
        } catch (e: Exception) {
            FilmOutcome.Failed("导出完成了，但没能写入 ${output.name}")
        }
    }

    private fun probeSlice(slice: ExportSlice, ffmpegBin: String): SliceShape {
        if (slice.isStill) {
            // 图片没有容器可探测；它会在 filter 里被 scale+pad 到画布尺寸
            return SliceShape(0, 0, 30.0, hasVideo = true, hasAudio = false)
        }
        val info: MediaInfo = MediaProbe.probe(slice.file, ffmpegBin)
        return SliceShape(
            width = info.width,
            height = info.height,
            fps = info.fps,
            hasVideo = info.hasVideo,
            hasAudio = info.hasAudio,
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
     * 只认 `.mp4.tmp` 这个完整后缀，别的一律不碰。
     *
     * @return 释放的字节数
     */
    fun sweepFilms(filmsDir: File, isOutputBusy: (File) -> Boolean = { false }): Long {
        if (!filmsDir.exists()) return 0L
        return try {
            var freed = 0L
            filmsDir.listFiles()
                ?.filter {
                    it.isFile && (it.name.endsWith(".mp4$TEMP_SUFFIX") || it.name.endsWith(".mp4$FILTER_SCRIPT_SUFFIX"))
                }
                ?.forEach { file ->
                    val targetName = when {
                        file.name.endsWith(TEMP_SUFFIX) -> file.name.removeSuffix(TEMP_SUFFIX)
                        else -> file.name.removeSuffix(FILTER_SCRIPT_SUFFIX)
                    }
                    if (isOutputBusy(File(filmsDir, targetName))) return@forEach
                    val size = file.length()
                    if (file.delete()) {
                        freed += size
                        AppLog.i(TAG, "清掉没导完的成片残留 ${file.name}")
                    } else {
                        AppLog.w(TAG, "成片残留删不掉：${file.absolutePath}")
                    }
                }
            freed
        } catch (e: Exception) {
            AppLog.e(TAG, "清理成片残留失败：${e.message}", e)
            0L
        }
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
