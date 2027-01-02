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
internal fun canvasOf(shapes: List<SliceShape>, settings: ClipCanvasSettings = ClipCanvasSettings()): Canvas {
    val realVideos = shapes.filter { !it.isStill && it.hasVideo && it.width > 0 && it.height > 0 }
    val candidates = if (realVideos.isNotEmpty()) {
        realVideos
    } else {
        shapes.filter { it.hasVideo && it.width > 0 && it.height > 0 }
    }
    val base = candidates.maxByOrNull { it.width.toLong() * it.height }
    val resolved = resolveCanvasDimensions(
        baseWidth = base?.width ?: 1280,
        baseHeight = base?.height ?: 720,
        baseFps = base?.fps ?: 30.0,
        settings = settings,
    )
    return Canvas(resolved.width, resolved.height, resolved.fps)
}

internal fun needsSilentAudio(slice: ExportSlice, shape: SliceShape?): Boolean {
    val hasAudio = shape?.hasAudio ?: false
    return slice.isStill || !hasAudio || slice.muted || !slice.keyframes.hasNonZeroVolume(slice.volume)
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
internal fun atempoFiltersFor(speed: Float): List<String> =
    atempoFiltersForRate(sanitizeSpeed(speed).toDouble())

internal fun atempoFiltersForRate(rate: Double): List<String> {
    val target = rate.coerceIn(ClipSpeedCurve.MIN_CURVE_SPEED.toDouble(), ClipSpeedCurve.MAX_CURVE_SPEED.toDouble())
    if (kotlin.math.abs(target - 1.0) < 0.0005) return emptyList()
    val filters = ArrayList<String>(4)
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
    lutFilesBySliceIndex: Map<Int, String> = emptyMap(),
): String {
    val filters = ArrayList<String>(plan.slices.size * 2 + 1)
    val concatInputs = StringBuilder()
    val w = canvas.width
    val h = canvas.height
    val fpsArg = formatFpsArg(canvas.fps)

    for ((i, slice) in plan.slices.withIndex()) {
        val speed = if (slice.isStill) 1f else sanitizeSpeed(slice.speed)
        val curve = if (slice.isStill) null else slice.speedCurve
        val durArg = secondsOf(slice.durationMillis)
        val videoPts = when {
            curve != null ->
                "setpts='${curve.buildFfmpegSetptsExpression(slice.sourceDurationMillis.toDouble() / 1000.0)}'"
            kotlin.math.abs(speed - 1f) > 0.0005f ->
                "setpts=(PTS-STARTPTS)/${formatDecimalArg(speed.toDouble())}"
            else ->
                "setpts=PTS-STARTPTS"
        }
        val videoReverse = if (!slice.isStill && slice.reversed) "reverse," else ""
        val (vFadeIn, vFadeOut) = if (slice.isStill) 0L to 0L else sanitizeFadePair(slice.fadeInMillis, slice.fadeOutMillis, slice.durationMillis)
        val videoFades = buildString {
            if (vFadeIn > 0L) append(",fade=t=in:st=0:d=${secondsOf(vFadeIn)}")
            if (vFadeOut > 0L) append(",fade=t=out:st=${secondsOf((slice.durationMillis - vFadeOut).coerceAtLeast(0L))}:d=${secondsOf(vFadeOut)}")
        }
        buildVideoSliceFilters(
            index = i,
            slice = slice,
            w = w,
            h = h,
            fpsArg = fpsArg,
            durArg = durArg,
            videoReverse = videoReverse,
            videoPts = videoPts,
            videoFades = videoFades,
            outFilters = filters,
            lutRelFilename = lutFilesBySliceIndex[i],
        )

        if (silentAudioIndex.containsKey(i)) {
            val audioInput = silentAudioIndex.getValue(i)
            filters += "[$audioInput:a]aresample=48000," +
                "aformat=sample_fmts=fltp:channel_layouts=stereo," +
                "asetpts=PTS-STARTPTS,apad,atrim=duration=$durArg,asetpts=PTS-STARTPTS[a$i]"
        } else {
            val vol = sanitizeVolume(slice.volume)
            val (aFadeIn, aFadeOut) = sanitizeFadePair(slice.audioFadeInMillis, slice.audioFadeOutMillis, slice.durationMillis)
            val enhanceSteps = AudioEnhanceFilters.buildExportFilterSteps(slice.audioEnhance)
            val hasVolKf = slice.keyframes.hasTrack(KeyframeProperty.VOLUME)
            val postTempoChain = ArrayList<String>(12)
            postTempoChain += enhanceSteps
            if (hasVolKf) {
                val volExpr = KeyframeFfmpegCompiler.buildScalarExpression(
                    slice.keyframes.points(KeyframeProperty.VOLUME),
                    fallback = vol,
                    timeVar = "t",
                )
                postTempoChain += "asetnsamples=n=256:p=0"
                postTempoChain += "volume='clip($volExpr,0,2)':eval=frame"
            } else if (kotlin.math.abs(vol - 1f) > 0.001f) {
                postTempoChain += "volume=${formatDecimalArg(vol.toDouble())}"
            }
            postTempoChain += "apad"
            postTempoChain += "atrim=duration=$durArg"
            postTempoChain += "asetpts=PTS-STARTPTS"
            if (aFadeIn > 0L) {
                postTempoChain += "afade=t=in:st=0:d=${secondsOf(aFadeIn)}"
            }
            if (aFadeOut > 0L) {
                postTempoChain += "afade=t=out:st=${secondsOf((slice.durationMillis - aFadeOut).coerceAtLeast(0L))}:d=${secondsOf(aFadeOut)}"
            }

            if (curve != null) {
                val chunks = curve.planAudioAtempoChunks(slice.sourceDurationMillis)
                if (chunks.size > 1) {
                    val preSteps = ArrayList<String>(4)
                    preSteps += "asetpts=PTS-STARTPTS"
                    preSteps += "aresample=48000:async=1:first_pts=0"
                    preSteps += "aformat=sample_fmts=fltp:channel_layouts=stereo"
                    if (slice.reversed) preSteps += "areverse"
                    val splitOut = StringBuilder()
                    for (k in chunks.indices) splitOut.append("[asrc_${i}_$k]")
                    filters += "[$i:a]${preSteps.joinToString(",")},asplit=${chunks.size}$splitOut"
                    val chunkConcatIn = StringBuilder()
                    for ((k, ch) in chunks.withIndex()) {
                        val cStart = formatDecimalArg(ch.sourceStartSec)
                        val cEnd = formatDecimalArg(ch.sourceEndSec)
                        val cDur = formatDecimalArg(ch.outputDurationSec)
                        val cChain = ArrayList<String>(8)
                        cChain += "atrim=start=$cStart:end=$cEnd"
                        cChain += "asetpts=PTS-STARTPTS"
                        cChain += atempoFiltersForRate(ch.effectiveSpeed)
                        cChain += "apad"
                        cChain += "atrim=duration=$cDur"
                        cChain += "asetpts=PTS-STARTPTS"
                        filters += "[asrc_${i}_$k]${cChain.joinToString(",")}[achk_${i}_$k]"
                        chunkConcatIn.append("[achk_${i}_$k]")
                    }
                    filters += "${chunkConcatIn}concat=n=${chunks.size}:v=0:a=1,${postTempoChain.joinToString(",")}[a$i]"
                } else {
                    val effRate = chunks.firstOrNull()?.effectiveSpeed ?: curve.averageSpeed().toDouble()
                    val audioChain = ArrayList<String>(14)
                    audioChain += "asetpts=PTS-STARTPTS"
                    audioChain += "aresample=48000:async=1:first_pts=0"
                    audioChain += "aformat=sample_fmts=fltp:channel_layouts=stereo"
                    if (slice.reversed) audioChain += "areverse"
                    audioChain += atempoFiltersForRate(effRate)
                    audioChain += postTempoChain
                    filters += "[$i:a]${audioChain.joinToString(",")}[a$i]"
                }
            } else {
                val audioChain = ArrayList<String>(14)
                audioChain += "asetpts=PTS-STARTPTS"
                audioChain += "aresample=48000:async=1:first_pts=0"
                audioChain += "aformat=sample_fmts=fltp:channel_layouts=stereo"
                if (!slice.isStill && slice.reversed) {
                    audioChain += "areverse"
                }
                audioChain += atempoFiltersFor(speed)
                audioChain += postTempoChain
                filters += "[$i:a]${audioChain.joinToString(",")}[a$i]"
            }
        }

        concatInputs.append("[v$i][a$i]")
    }
    val activeAudioSlices = plan.audioSlices.filter {
        !it.disabled && !it.muted && it.keyframes.hasNonZeroVolume(it.volume) && it.durationMillis > 0L
    }
    val mainVideoOut = "[vout]"
    val mainAudioOut = if (activeAudioSlices.isEmpty()) "[aout]" else "[amain]"
    val hasAnyRawTransition = plan.slices.size > 1 && plan.slices.dropLast(1).any { sanitizeClipTransition(it.transitionOut) != null }
    if (!hasAnyRawTransition) {
        filters += "${concatInputs}concat=n=${plan.slices.size}:v=1:a=1$mainVideoOut$mainAudioOut"
    } else {
        appendTransitionAwareJoin(
            plan = plan,
            fpsArg = fpsArg,
            mainVideoOut = mainVideoOut,
            mainAudioOut = mainAudioOut,
            outFilters = filters,
        )
    }
    if (activeAudioSlices.isNotEmpty()) {
        val audioBaseIndex = plan.slices.size + silentAudioIndex.size
        val filmDurArg = secondsOf(plan.filmMillis.coerceAtLeast(1L))
        val plainLabels = ArrayList<String>(activeAudioSlices.size)
        val duckedByConfig = LinkedHashMap<ClipAudioDucking, MutableList<String>>()

        for ((j, audio) in activeAudioSlices.withIndex()) {
            val inputIdx = audioBaseIndex + j
            val durMs = audio.durationMillis
            val durArg = secondsOf(durMs)
            val vol = sanitizeVolume(audio.volume)
            val (aFadeIn, aFadeOut) = sanitizeFadePair(audio.fadeInMillis, audio.fadeOutMillis, durMs)
            val chain = ArrayList<String>(14)
            chain += "asetpts=PTS-STARTPTS"
            chain += "aresample=48000:async=1:first_pts=0"
            chain += "aformat=sample_fmts=fltp:channel_layouts=stereo"
            chain += AudioEnhanceFilters.buildExportFilterSteps(audio.audioEnhance)
            if (audio.keyframes.hasTrack(KeyframeProperty.VOLUME)) {
                val volExpr = KeyframeFfmpegCompiler.buildScalarExpression(
                    audio.keyframes.points(KeyframeProperty.VOLUME),
                    fallback = vol,
                    timeVar = "t",
                )
                chain += "asetnsamples=n=256:p=0"
                chain += "volume='clip($volExpr,0,2)':eval=frame"
            } else if (kotlin.math.abs(vol - 1f) > 0.001f) {
                chain += "volume=${formatDecimalArg(vol.toDouble())}"
            }
            chain += "atrim=duration=$durArg"
            chain += "asetpts=PTS-STARTPTS"
            // 淡入淡出必须在 adelay 之前，否则 st=0 会落在前导静音里。
            if (aFadeIn > 0L) chain += "afade=t=in:st=0:d=${secondsOf(aFadeIn)}"
            if (aFadeOut > 0L) chain += "afade=t=out:st=${secondsOf((durMs - aFadeOut).coerceAtLeast(0L))}:d=${secondsOf(aFadeOut)}"
            if (audio.atMillis > 0L) chain += "adelay=${audio.atMillis}|${audio.atMillis}"
            chain += "apad"
            chain += "atrim=duration=$filmDurArg"
            chain += "asetpts=PTS-STARTPTS"
            val bgmLabel = "[bgm$j]"
            filters += "[$inputIdx:a]${chain.joinToString(",")}$bgmLabel"
            val cleanDuck = audio.ducking.sanitized()
            if (cleanDuck.enabled && cleanDuck.duckToVolume < 0.999f) {
                duckedByConfig.computeIfAbsent(cleanDuck) { ArrayList() }.add(bgmLabel)
            } else {
                plainLabels += bgmLabel
            }
        }

        if (duckedByConfig.isEmpty()) {
            val mixLabels = StringBuilder("[amain]")
            plainLabels.forEach { mixLabels.append(it) }
            filters += "${mixLabels}amix=inputs=${1 + plainLabels.size}:duration=first:dropout_transition=0:normalize=0,alimiter=limit=0.99:level=disabled[aout]"
        } else {
            val scCount = duckedByConfig.size
            val scSplitOutputs = StringBuilder("[amain_mix]")
            for (g in 0 until scCount) scSplitOutputs.append("[amain_sc_$g]")
            filters += "[amain]aresample=48000,aformat=sample_fmts=fltp:channel_layouts=stereo," +
                "apad,atrim=duration=$filmDurArg,asetpts=PTS-STARTPTS,asplit=${1 + scCount}$scSplitOutputs"
            val finalMixInputs = ArrayList<String>(1 + plainLabels.size + scCount)
            finalMixInputs += "[amain_mix]"
            finalMixInputs += plainLabels
            var gIdx = 0
            for ((duckCfg, labels) in duckedByConfig) {
                val busLabel = if (labels.size == 1) {
                    labels[0]
                } else {
                    val merged = "[bgm_duck_bus_$gIdx]"
                    filters += "${labels.joinToString("")}amix=inputs=${labels.size}:duration=first:dropout_transition=0:normalize=0$merged"
                    merged
                }
                val duckOut = "[bgm_ducked_$gIdx]"
                filters += AudioDuckingEngine.buildFfmpegDryWetSidechainFilter(
                    bgmBusLabel = busLabel,
                    sidechainLabel = "[amain_sc_$gIdx]",
                    outLabel = duckOut,
                    ducking = duckCfg,
                    idSuffix = gIdx.toString(),
                )
                finalMixInputs += duckOut
                gIdx++
            }
            filters += "${finalMixInputs.joinToString("")}amix=inputs=${finalMixInputs.size}:duration=first:dropout_transition=0:normalize=0,alimiter=limit=0.99:level=disabled[aout]"
        }
    }
    return filters.joinToString(";")
}

private data class SliceGroup(
    val indices: List<Int>,
    val durationMillis: Long,
    val rawTransitionOut: ClipTransition?,
)

private fun appendTransitionAwareJoin(
    plan: ExportPlan.Ready,
    fpsArg: String,
    mainVideoOut: String,
    mainAudioOut: String,
    outFilters: MutableList<String>,
) {
    val groups = ArrayList<SliceGroup>()
    var curIndices = ArrayList<Int>()
    var curDur = 0L
    for ((i, slice) in plan.slices.withIndex()) {
        curIndices += i
        curDur += slice.durationMillis
        val tr = if (i < plan.slices.lastIndex) sanitizeClipTransition(slice.transitionOut) else null
        if (tr != null || i == plan.slices.lastIndex) {
            groups += SliceGroup(curIndices, curDur, tr)
            curIndices = ArrayList()
            curDur = 0L
        }
    }

    // 按前后组时长夹紧并取偶数毫秒（2 * half），确保 tpad + xfade 总时长零漂移。
    val effectiveSeams = Array(maxOf(0, groups.size - 1)) { k ->
        val raw = groups[k].rawTransitionOut ?: return@Array null
        val maxMs = maxTransitionMillisBetween(groups[k].durationMillis, groups[k + 1].durationMillis)
        if (maxMs < MIN_TRANSITION_MILLIS) return@Array null
        val clamped = raw.durationMillis.coerceIn(MIN_TRANSITION_MILLIS, maxMs)
        val half = (clamped / 2L).coerceAtLeast(1L)
        ClipTransition(raw.type, half * 2L)
    }

    val audioLabels = ArrayList<String>(groups.size)
    for ((g, group) in groups.withIndex()) {
        val leftTr = if (g > 0) effectiveSeams[g - 1] else null
        val rightTr = if (g < effectiveSeams.size) effectiveSeams[g] else null
        val leftHalf = leftTr?.let { it.durationMillis / 2L } ?: 0L
        val rightHalf = rightTr?.let { it.durationMillis / 2L } ?: 0L

        val vSteps = ArrayList<String>(7)
        vSteps += "fps=$fpsArg"
        vSteps += "format=yuv420p"
        if (leftTr?.type == ClipTransitionType.FADE_BLACK || leftTr?.type == ClipTransitionType.FADE_WHITE) {
            val color = if (leftTr.type == ClipTransitionType.FADE_WHITE) "white" else "black"
            vSteps += "fade=t=in:st=0:d=${secondsOf(leftHalf)}:c=$color"
        }
        if (rightTr?.type == ClipTransitionType.FADE_BLACK || rightTr?.type == ClipTransitionType.FADE_WHITE) {
            val color = if (rightTr.type == ClipTransitionType.FADE_WHITE) "white" else "black"
            vSteps += "fade=t=out:st=${secondsOf((group.durationMillis - rightHalf).coerceAtLeast(0L))}:d=${secondsOf(rightHalf)}:c=$color"
        }
        val startPad = if (leftTr?.type?.xfadeName != null) leftHalf else 0L
        val stopPad = if (rightTr?.type?.xfadeName != null) rightHalf else 0L
        if (startPad > 0L || stopPad > 0L) {
            val padArgs = ArrayList<String>(4)
            if (startPad > 0L) {
                padArgs += "start_mode=clone"
                padArgs += "start_duration=${secondsOf(startPad)}"
            }
            if (stopPad > 0L) {
                padArgs += "stop_mode=clone"
                padArgs += "stop_duration=${secondsOf(stopPad)}"
            }
            vSteps += "tpad=${padArgs.joinToString(":")}"
        }
        // fps 之后必须把时间基统一回 AVTB，与 concat 输出严格对齐。
        vSteps += "settb=AVTB"
        if (group.indices.size == 1) {
            outFilters += "[v${group.indices[0]}]${vSteps.joinToString(",")}[vg$g]"
        } else {
            val ins = group.indices.joinToString("") { "[v$it]" }
            outFilters += "${ins}concat=n=${group.indices.size}:v=1:a=0,${vSteps.joinToString(",")}[vg$g]"
        }

        val aSteps = ArrayList<String>(2)
        if (leftHalf > 0L) {
            aSteps += "afade=t=in:st=0:d=${secondsOf(leftHalf)}"
        }
        if (rightHalf > 0L) {
            aSteps += "afade=t=out:st=${secondsOf((group.durationMillis - rightHalf).coerceAtLeast(0L))}:d=${secondsOf(rightHalf)}"
        }
        val aLabel = "[ag$g]"
        if (group.indices.size == 1) {
            val srcA = "[a${group.indices[0]}]"
            outFilters += if (aSteps.isEmpty()) "${srcA}anull$aLabel" else "${srcA}${aSteps.joinToString(",")}$aLabel"
        } else {
            val ins = group.indices.joinToString("") { "[a$it]" }
            val tail = if (aSteps.isEmpty()) "" else ",${aSteps.joinToString(",")}"
            outFilters += "${ins}concat=n=${group.indices.size}:v=0:a=1$tail$aLabel"
        }
        audioLabels += aLabel
    }

    if (groups.size == 1) {
        outFilters += "[vg0]null$mainVideoOut"
        outFilters += "${audioLabels[0]}anull$mainAudioOut"
        return
    }

    var curVideoLabel = "[vg0]"
    var accMs = groups[0].durationMillis
    for (k in 0 until groups.size - 1) {
        val seamTr = effectiveSeams[k]
        val nextVideoLabel = "[vg${k + 1}]"
        val outLabel = if (k == groups.size - 2) mainVideoOut else "[vx$k]"
        val xfadeName = seamTr?.type?.xfadeName
        if (seamTr != null && xfadeName != null) {
            val half = seamTr.durationMillis / 2L
            val offsetMs = (accMs - half).coerceAtLeast(0L)
            outFilters += "$curVideoLabel${nextVideoLabel}xfade=transition=$xfadeName:duration=${secondsOf(seamTr.durationMillis)}:offset=${secondsOf(offsetMs)},settb=AVTB$outLabel"
        } else {
            // concat 会将时间基重置为 AVTB（1/1000000），统一补 settb=AVTB 与 [vg*] 保持一致，避免后续 xfade 报 -22。
            outFilters += "$curVideoLabel${nextVideoLabel}concat=n=2:v=1:a=0,settb=AVTB$outLabel"
        }
        curVideoLabel = outLabel
        accMs += groups[k + 1].durationMillis
    }
    outFilters += "${audioLabels.joinToString("")}concat=n=${audioLabels.size}:v=0:a=1$mainAudioOut"
}

internal fun buildColorAdjustFilterSteps(
    raw: ClipColorAdjust,
    lutRelFilename: String? = null,
): List<String> {
    val c = sanitizeClipColorAdjust(raw)
    if (c.isDefault && lutRelFilename.isNullOrBlank()) return emptyList()
    val steps = ArrayList<String>(5)
    val hasContrastOrBrightness = kotlin.math.abs(c.brightness) >= 0.001f || kotlin.math.abs(c.contrast) >= 0.001f
    val hasSaturation = kotlin.math.abs(c.saturation) >= 0.001f
    val hasTemperature = kotlin.math.abs(c.temperature) >= 0.001f
    val hasMatrix = hasContrastOrBrightness || hasSaturation || hasTemperature
    // 与预览侧 Skia [0,1] RGB 颜色矩阵严格等价：先切 rgb24，仅做一次 YUV↔RGB 往返。
    if (hasMatrix || !lutRelFilename.isNullOrBlank()) {
        steps += "format=rgb24"
    }
    if (hasContrastOrBrightness) {
        val k = (1.0 + c.contrast.toDouble()).coerceIn(0.0, 2.0)
        val off255 = (0.5 * (1.0 - k) + c.brightness.toDouble()) * 255.0
        val sign = if (off255 >= 0.0) "+" else ""
        val expr = "clip(val*${formatDecimalArg(k)}$sign${formatDecimalArg(off255)},0,255)"
        steps += "lutrgb=r='$expr':g='$expr':b='$expr'"
    }
    if (hasSaturation || hasTemperature) {
        val s = (1.0 + c.saturation.toDouble()).coerceIn(0.0, 2.0)
        val sr = (1.0 - s) * 0.2126
        val sg = (1.0 - s) * 0.7152
        val sb = (1.0 - s) * 0.0722
        val t = c.temperature.toDouble()
        val tr = (1.0 + 0.22 * t).coerceIn(0.5, 1.5)
        val tg = (1.0 + 0.04 * t).coerceIn(0.5, 1.5)
        val tb = (1.0 - 0.22 * t).coerceIn(0.5, 1.5)
        val rr = formatDecimalArg(tr * (sr + s))
        val rg = formatDecimalArg(tr * sg)
        val rb = formatDecimalArg(tr * sb)
        val gr = formatDecimalArg(tg * sr)
        val gg = formatDecimalArg(tg * (sg + s))
        val gb = formatDecimalArg(tg * sb)
        val br = formatDecimalArg(tb * sr)
        val bg = formatDecimalArg(tb * sg)
        val bb = formatDecimalArg(tb * (sb + s))
        steps += "colorchannelmixer=rr=$rr:rg=$rg:rb=$rb:gr=$gr:gg=$gg:gb=$gb:br=$br:bg=$bg:bb=$bb"
    }
    if (!lutRelFilename.isNullOrBlank()) {
        steps += "lut3d=file=$lutRelFilename:interp=trilinear"
    }
    if (c.sharpen >= 0.001f) {
        val amount = (c.sharpen.toDouble() * 1.8).coerceIn(0.0, 1.8)
        steps += "unsharp=5:5:${formatDecimalArg(amount)}:5:5:0.0"
    }
    return steps
}

private fun signedOffsetExpr(px: Int): String = when {
    px > 0 -> "+$px"
    px < 0 -> "$px"
    else -> ""
}

private fun buildVideoSliceFilters(
    index: Int,
    slice: ExportSlice,
    w: Int,
    h: Int,
    fpsArg: String,
    durArg: String,
    videoReverse: String,
    videoPts: String,
    videoFades: String,
    outFilters: MutableList<String>,
    lutRelFilename: String? = null,
) {
    val t = sanitizeClipTransform(slice.transform)
    val c = sanitizeClipColorAdjust(slice.colorAdjust)
    val colorSteps = buildColorAdjustFilterSteps(c, lutRelFilename)
    val kf = slice.keyframes
    val hasOffsetXKf = kf.hasTrack(KeyframeProperty.OFFSET_X)
    val hasOffsetYKf = kf.hasTrack(KeyframeProperty.OFFSET_Y)
    val hasScaleKf = kf.hasTrack(KeyframeProperty.SCALE)
    val hasRotKf = kf.hasTrack(KeyframeProperty.ROTATION)
    val hasOpacityKf = kf.hasTrack(KeyframeProperty.OPACITY)
    val hasVideoKeyframes = hasOffsetXKf || hasOffsetYKf || hasScaleKf || hasRotKf || hasOpacityKf

    if (!hasVideoKeyframes && t.isDefault && colorSteps.isEmpty()) {
        outFilters += "[$index:v]$videoReverse$videoPts," +
            "scale=$w:$h:force_original_aspect_ratio=decrease," +
            "pad=$w:$h:(ow-iw)/2:(oh-ih)/2,setsar=1,fps=$fpsArg," +
            "format=yuv420p,trim=duration=$durArg,setpts=PTS-STARTPTS$videoFades[v$index]"
        return
    }

    if (!hasVideoKeyframes && t.isDefault) {
        outFilters += "[$index:v]$videoReverse$videoPts," +
            "scale=$w:$h:force_original_aspect_ratio=decrease," +
            "${colorSteps.joinToString(",")}," +
            "pad=$w:$h:(ow-iw)/2:(oh-ih)/2,setsar=1,fps=$fpsArg," +
            "format=yuv420p,trim=duration=$durArg,setpts=PTS-STARTPTS$videoFades[v$index]"
        return
    }

    val colorSuffix = if (colorSteps.isNotEmpty()) ",${colorSteps.joinToString(",")}" else ""
    if (hasVideoKeyframes) {
        val fgPre = ArrayList<String>(8)
        if (t.flipH) fgPre += "hflip"
        if (t.flipV) fgPre += "vflip"
        fgPre += "scale=$w:$h:force_original_aspect_ratio=decrease"
        fgPre += "fps=$fpsArg"
        fgPre += "format=rgba"

        val baseFgInput: String
        if (t.backgroundMode == ClipBackgroundMode.BLUR) {
            val minEdge = minOf(w, h)
            val maxSafeLumaR = (minEdge / 2 - 1).coerceAtLeast(0)
            val blurR = minOf(60, maxOf(2, minEdge / 36), maxSafeLumaR)
            val maxSafeChromaR = (minEdge / 4 - 1).coerceAtLeast(0)
            val chromaR = minOf(blurR / 2, maxSafeChromaR).coerceAtLeast(0)
            val blurStep = when {
                blurR >= 1 && chromaR >= 1 -> ",boxblur=luma_radius=$blurR:luma_power=2:chroma_radius=$chromaR:chroma_power=2"
                blurR >= 1 -> ",boxblur=luma_radius=$blurR:luma_power=2:chroma_radius=0:chroma_power=1"
                else -> ""
            }
            outFilters += "[$index:v]$videoReverse$videoPts$colorSuffix,split[bgsrc$index][fgsrc$index]"
            outFilters += "[bgsrc$index]scale=$w:$h:force_original_aspect_ratio=increase,crop=$w:$h$blurStep,format=yuv420p[bg$index]"
            outFilters += "[fgsrc$index]${fgPre.joinToString(",")}[fgpre$index]"
            baseFgInput = "[fgpre$index]"
        } else {
            outFilters += "color=c=black:s=${w}x${h}:r=$fpsArg:d=$durArg,format=yuv420p[bg$index]"
            outFilters += "[$index:v]$videoReverse$videoPts$colorSuffix,${fgPre.joinToString(",")}[fgpre$index]"
            baseFgInput = "[fgpre$index]"
        }

        var fgCur = baseFgInput
        if (hasOpacityKf) {
            val opExpr = KeyframeFfmpegCompiler.buildScalarExpression(kf.points(KeyframeProperty.OPACITY), t.opacity, "T")
            outFilters += "color=c=black:s=2x2:r=$fpsArg:d=$durArg,format=gray,geq=lum='255*clip($opExpr,0,1)'[amask_raw_$index]"
            outFilters += "[amask_raw_$index]${fgCur}scale2ref=flags=neighbor[amask_$index][fg_ref_$index]"
            outFilters += "[fg_ref_$index][amask_$index]alphamerge[fg_op_$index]"
            fgCur = "[fg_op_$index]"
        } else if (t.opacity < 0.999f) {
            outFilters += "${fgCur}colorchannelmixer=aa=${formatDecimalArg(t.opacity.toDouble())}[fg_op_$index]"
            fgCur = "[fg_op_$index]"
        }

        val postFg = ArrayList<String>(4)
        if (hasRotKf) {
            val rotExpr = KeyframeFfmpegCompiler.buildScalarExpression(kf.points(KeyframeProperty.ROTATION), t.rotationDeg, "t")
            postFg += "rotate=a='($rotExpr)*PI/180':ow='2*ceil(hypot(iw,ih)/2)':oh='2*ceil(hypot(iw,ih)/2)':c=none"
        } else if (kotlin.math.abs(t.rotationDeg) >= 0.01f) {
            val radArg = formatDecimalArg(t.rotationDeg.toDouble() * Math.PI / 180.0)
            postFg += "rotate=$radArg:ow=rotw($radArg):oh=roth($radArg):c=none"
        }
        if (hasScaleKf) {
            val scaleExpr = KeyframeFfmpegCompiler.buildScalarExpression(kf.points(KeyframeProperty.SCALE), t.scale, "t")
            val maxW = evenFloor(w * 2).coerceAtLeast(2)
            val maxH = evenFloor(h * 2).coerceAtLeast(2)
            postFg += "scale=w='min($maxW,max(2,2*trunc(iw*clip($scaleExpr,0.05,4)/2)))':h='min($maxH,max(2,2*trunc(ih*clip($scaleExpr,0.05,4)/2)))':eval=frame"
        } else if (kotlin.math.abs(t.scale - 1f) >= 0.0001f) {
            val fitW = evenFloor(kotlin.math.round(w.toDouble() * t.scale.toDouble()).toInt()).coerceAtLeast(2)
            val fitH = evenFloor(kotlin.math.round(h.toDouble() * t.scale.toDouble()).toInt()).coerceAtLeast(2)
            postFg += "scale=$fitW:$fitH:force_original_aspect_ratio=decrease"
        }
        val finalFg = if (postFg.isEmpty()) fgCur else {
            outFilters += "${fgCur}${postFg.joinToString(",")}[fg$index]"
            "[fg$index]"
        }

        val xExpr = if (hasOffsetXKf) {
            val oxExpr = KeyframeFfmpegCompiler.buildScalarExpression(kf.points(KeyframeProperty.OFFSET_X), t.offsetX, "t")
            "'(W-w)/2+W*($oxExpr)'"
        } else {
            val dx = kotlin.math.round(t.offsetX.toDouble() * w.toDouble()).toInt()
            "(W-w)/2${signedOffsetExpr(dx)}"
        }
        val yExpr = if (hasOffsetYKf) {
            val oyExpr = KeyframeFfmpegCompiler.buildScalarExpression(kf.points(KeyframeProperty.OFFSET_Y), t.offsetY, "t")
            "'(H-h)/2+H*($oyExpr)'"
        } else {
            val dy = kotlin.math.round(t.offsetY.toDouble() * h.toDouble()).toInt()
            "(H-h)/2${signedOffsetExpr(dy)}"
        }
        outFilters += "[bg$index]${finalFg}overlay=x=$xExpr:y=$yExpr:eval=frame:format=auto:eof_action=repeat," +
            "setsar=1,fps=$fpsArg,format=yuv420p,trim=duration=$durArg,setpts=PTS-STARTPTS$videoFades[v$index]"
        return
    }

    val fgSteps = ArrayList<String>(8)
    if (t.flipH) fgSteps += "hflip"
    if (t.flipV) fgSteps += "vflip"
    val fitW = evenFloor(kotlin.math.round(w.toDouble() * t.scale.toDouble()).toInt()).coerceAtLeast(2)
    val fitH = evenFloor(kotlin.math.round(h.toDouble() * t.scale.toDouble()).toInt()).coerceAtLeast(2)
    fgSteps += "scale=$fitW:$fitH:force_original_aspect_ratio=decrease"
    val needsAlpha = kotlin.math.abs(t.rotationDeg) >= 0.01f || t.opacity < 0.999f
    if (needsAlpha) {
        fgSteps += "format=rgba"
    }
    if (t.opacity < 0.999f) {
        fgSteps += "colorchannelmixer=aa=${formatDecimalArg(t.opacity.toDouble())}"
    }
    if (kotlin.math.abs(t.rotationDeg) >= 0.01f) {
        val radArg = formatDecimalArg(t.rotationDeg.toDouble() * Math.PI / 180.0)
        fgSteps += "rotate=$radArg:ow=rotw($radArg):oh=roth($radArg):c=none"
    }

    val dx = kotlin.math.round(t.offsetX.toDouble() * w.toDouble()).toInt()
    val dy = kotlin.math.round(t.offsetY.toDouble() * h.toDouble()).toInt()

    if (t.backgroundMode == ClipBackgroundMode.BLUR) {
        val minEdge = minOf(w, h)
        // 按画布短边等比缩放模糊半径，同时夹紧到 boxblur 合法区间（极小画布 < 6px 安全跳过）。
        val maxSafeLumaR = (minEdge / 2 - 1).coerceAtLeast(0)
        val blurR = minOf(60, maxOf(2, minEdge / 36), maxSafeLumaR)
        val maxSafeChromaR = (minEdge / 4 - 1).coerceAtLeast(0)
        val chromaR = minOf(blurR / 2, maxSafeChromaR).coerceAtLeast(0)
        val blurStep = when {
            blurR >= 1 && chromaR >= 1 ->
                ",boxblur=luma_radius=$blurR:luma_power=2:chroma_radius=$chromaR:chroma_power=2"
            blurR >= 1 ->
                ",boxblur=luma_radius=$blurR:luma_power=2:chroma_radius=0:chroma_power=1"
            else -> ""
        }
        outFilters += "[$index:v]$videoReverse$videoPts$colorSuffix,split[bgsrc$index][fgsrc$index]"
        outFilters += "[bgsrc$index]scale=$w:$h:force_original_aspect_ratio=increase,crop=$w:$h" +
            "$blurStep,format=yuv420p[bg$index]"
        outFilters += "[fgsrc$index]${fgSteps.joinToString(",")}[fg$index]"
    } else {
        outFilters += "color=c=black:s=${w}x${h}:r=$fpsArg:d=$durArg,format=yuv420p[bg$index]"
        outFilters += "[$index:v]$videoReverse$videoPts$colorSuffix,${fgSteps.joinToString(",")}[fg$index]"
    }

    outFilters += "[bg$index][fg$index]overlay=x=(W-w)/2${signedOffsetExpr(dx)}:y=(H-h)/2${signedOffsetExpr(dy)}:" +
        "format=auto:eof_action=repeat,setsar=1,fps=$fpsArg,format=yuv420p," +
        "trim=duration=$durArg,setpts=PTS-STARTPTS$videoFades[v$index]"
}

private fun replaceLastTag(graph: String, target: String, replacement: String): String {
    val idx = graph.lastIndexOf(target)
    return if (idx >= 0) graph.substring(0, idx) + replacement + graph.substring(idx + target.length) else graph
}

internal fun appendPipOverlayFilters(
    baseGraph: String,
    pipSlices: List<ExportPipSlice>,
    pipBaseIndex: Int,
    canvas: Canvas,
): String {
    if (pipSlices.isEmpty()) return baseGraph
    var graph = replaceLastTag(baseGraph, "[vout]", "[vpipbase]")
    var prevLabel = "[vpipbase]"
    for ((idx, pip) in pipSlices.withIndex()) {
        val inputIdx = pipBaseIndex + idx
        val startSec = secondsOf(pip.startAtMillis)
        val endSec = secondsOf(pip.startAtMillis + pip.durationMillis)
        val kf = pip.keyframes
        val hasXKf = kf.hasTrack(KeyframeProperty.OFFSET_X)
        val hasYKf = kf.hasTrack(KeyframeProperty.OFFSET_Y)
        val hasScaleKf = kf.hasTrack(KeyframeProperty.SCALE)
        val hasRotKf = kf.hasTrack(KeyframeProperty.ROTATION)
        val hasAnyKf = hasXKf || hasYKf || hasScaleKf || hasRotKf

        val maxW = evenFloor((canvas.width.toDouble() * pip.scale.coerceIn(0.05f, 1.5f).toDouble()).toInt()).coerceAtLeast(2)
        val maxH = evenFloor((canvas.height.toDouble() * pip.scale.coerceIn(0.05f, 1.5f).toDouble()).toInt()).coerceAtLeast(2)
        val pipChain = ArrayList<String>(7)
        if (hasScaleKf) {
            pipChain += "scale=${canvas.width}:${canvas.height}:force_original_aspect_ratio=decrease"
            pipChain += "format=rgba"
            val sExpr = KeyframeFfmpegCompiler.buildScalarExpression(kf.points(KeyframeProperty.SCALE), pip.scale, "t")
            pipChain += "scale=w='min(${canvas.width},max(2,2*trunc(iw*clip($sExpr,0.05,1.5)/2)))':h='min(${canvas.height},max(2,2*trunc(ih*clip($sExpr,0.05,1.5)/2)))':eval=frame"
        } else {
            pipChain += "scale=$maxW:$maxH:force_original_aspect_ratio=decrease"
            pipChain += "format=rgba"
        }
        if (pip.opacity < 0.999f) {
            pipChain += "colorchannelmixer=aa=${formatDecimalArg(pip.opacity.coerceIn(0f, 1f).toDouble())}"
        }
        if (hasRotKf) {
            val rotExpr = KeyframeFfmpegCompiler.buildScalarExpression(kf.points(KeyframeProperty.ROTATION), pip.rotationDeg, "t")
            pipChain += "rotate=a='($rotExpr)*PI/180':ow='2*ceil(hypot(iw,ih)/2)':oh='2*ceil(hypot(iw,ih)/2)':c=none"
        } else if (kotlin.math.abs(pip.rotationDeg) >= 0.01f) {
            val radArg = formatDecimalArg(pip.rotationDeg.toDouble() * Math.PI / 180.0)
            pipChain += "rotate=$radArg:ow=rotw($radArg):oh=roth($radArg):c=none"
        }
        pipChain += "setpts=PTS-STARTPTS+$startSec/TB"
        val pipLabel = "[pip$idx]"
        val outLabel = if (idx == pipSlices.lastIndex) "[vout]" else "[vpip$idx]"
        graph += ";[$inputIdx:v]${pipChain.joinToString(",")}$pipLabel"
        val localT = "(t-$startSec)"
        val xArg = if (hasXKf) {
            val pxExpr = KeyframeFfmpegCompiler.buildScalarExpression(kf.points(KeyframeProperty.OFFSET_X), pip.posX, localT)
            "'W*clip($pxExpr,0.05,0.95)-(w/2)'"
        } else {
            val cx = kotlin.math.round(canvas.width.toDouble() * pip.posX.coerceIn(0.05f, 0.95f).toDouble()).toInt()
            "$cx-(w/2)"
        }
        val yArg = if (hasYKf) {
            val pyExpr = KeyframeFfmpegCompiler.buildScalarExpression(kf.points(KeyframeProperty.OFFSET_Y), pip.posY, localT)
            "'H*clip($pyExpr,0.05,0.95)-(h/2)'"
        } else {
            val cy = kotlin.math.round(canvas.height.toDouble() * pip.posY.coerceIn(0.05f, 0.95f).toDouble()).toInt()
            "$cy-(h/2)"
        }
        val evalFlag = if (hasAnyKf) ":eval=frame" else ""
        graph += ";$prevLabel${pipLabel}overlay=x=$xArg:y=$yArg$evalFlag:enable='between(t,$startSec,$endSec)':eof_action=pass$outLabel"
        prevLabel = outLabel
    }
    return graph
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
    qualityCrf: Int = ClipExportQuality.STANDARD.crf,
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

    val activeAudioSlices = plan.audioSlices.filter {
        !it.disabled && !it.muted && it.keyframes.hasNonZeroVolume(it.volume) && it.durationMillis > 0L
    }
    for (audio in activeAudioSlices) {
        args += listOf(
            "-ss", secondsOf(audio.inMillis),
            "-t", secondsOf(audio.durationMillis),
            "-i", audio.file.absolutePath,
        )
    }

    val activePipSlices = plan.pipSlices.filter { it.durationMillis > 0L }
    for (pip in activePipSlices) {
        val ext = pip.file.extension.lowercase()
        when {
            pip.isStill && ext == "gif" -> args += listOf(
                "-stream_loop", "-1",
                "-ignore_loop", "0",
                "-t", secondsOf(pip.durationMillis),
                "-i", pip.file.absolutePath,
            )
            pip.isStill -> args += listOf(
                "-f", "image2",
                "-pattern_type", "none",
                "-loop", "1",
                "-framerate", fpsArg,
                "-t", secondsOf(pip.durationMillis),
                "-i", pip.file.absolutePath,
            )
            else -> args += listOf(
                "-t", secondsOf(pip.durationMillis),
                "-i", pip.file.absolutePath,
            )
        }
    }

    val soft = subtitleFile != null && subtitleMode == "soft"
    val burn = subtitleFile != null && subtitleMode == "burn"
    val subtitleInputIndex = plan.slices.size + silentAudioIndex.size + activeAudioSlices.size + activePipSlices.size
    if (soft) args += listOf("-i", subtitleFile!!.absolutePath)
    if (overlayInputArgs.isNotEmpty()) args += overlayInputArgs

    // 3. 归一化链 + concat（支持走脚本文件规避 Windows 32KB 命令行上限）
    if (filterScriptFile != null) {
        args += listOf("-filter_complex_script", filterScriptFile.absolutePath)
    } else {
        val baseGraph = appendPipOverlayFilters(
            buildFilterGraph(plan, shapes, canvas, silentAudioIndex),
            activePipSlices,
            plan.slices.size + silentAudioIndex.size + activeAudioSlices.size,
            canvas,
        )
        val graph = baseGraph +
            if (burn) ";[vout]subtitles=${FFmpegEngine.escapeFilterPath(subtitleFile!!)}[vsub]" else ""
        args += listOf("-filter_complex", graph)
    }
    args += listOf("-map", if (burn) "[vsub]" else "[vout]", "-map", "[aout]")
    if (soft) args += listOf("-map", "$subtitleInputIndex:s:0", "-c:s", "mov_text", "-metadata:s:s:0", "title=字幕")
    // 输出名字是 `xxx.mp4.tmp`，而 FFmpeg 只认**最后一个扩展名**：
    // `.tmp` 它不认识，于是报「Unable to choose an output format」并以 -22 退出。
    // 不能改成先写 `.mp4` 再改名 —— 那样半成品会被 `listFilms()` 当成成片列出来。
    args += listOf("-f", "mp4")
    args += encoder.encoderArgs(qualityCrf)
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
        canvasSettings: ClipCanvasSettings = ClipCanvasSettings(),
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
        var exportWorkDir: File? = null
        var subtitleFile: File? = null
        var styledAssFile: File? = null
        var textOverlayAssFile: File? = null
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
            val canvas = canvasOf(shapes, canvasSettings)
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

            val activeAudioCount = plan.audioSlices.count {
                !it.disabled && !it.muted && it.keyframes.hasNonZeroVolume(it.volume) && it.durationMillis > 0L
            }
            val activePipSlices = plan.pipSlices.filter { it.durationMillis > 0L }
            val pipBaseIndex = plan.slices.size + silentAudioIndex.size + activeAudioCount
            val softSubtitle = cues.isNotEmpty() && subtitleMode == "soft"

            fun ensureExportWorkDir(): File = exportWorkDir ?: File(outputDir, ".melocap-export-$nonce").apply {
                mkdirs()
                exportWorkDir = this
            }

            val lutFilesBySliceIndex = LinkedHashMap<Int, String>()
            for ((sliceIdx, slice) in plan.slices.withIndex()) {
                val c = sanitizeClipColorAdjust(slice.colorAdjust)
                if (!c.hasLutOrPreset) continue
                val lut = slice.resolvedLutFile?.let(LutPresets::parseCubeFile)
                    ?: c.filterPresetId?.let { LutPresets.generatePresetLut(it) }
                    ?: continue
                val relName = "lut_$sliceIdx.cube"
                LutPresets.writeCubeFile(lut, File(ensureExportWorkDir(), relName), intensity = c.filterIntensity)
                lutFilesBySliceIndex[sliceIdx] = relName
            }

            val activeTexts = plan.textOverlays
                .mapNotNull(::sanitizeClipTextOverlay)
                .filter { !it.disabled && it.startAtMillis < plan.filmMillis }
            val (fancyTexts, classicAssTexts) = activeTexts.partition { ov ->
                ov.presetId != FancyTextPreset.CLASSIC.id ||
                    kotlin.math.abs(ov.scale - 1f) >= 0.001f ||
                    kotlin.math.abs(ov.rotationDeg) >= 0.01f ||
                    ov.opacity < 0.999f ||
                    !ov.keyframes.isEmpty
            }

            val fancyTextInputArgs = ArrayList<String>()
            val fancyTextFiles = ArrayList<Pair<ClipTextOverlay, File>>(fancyTexts.size)
            val fpsArgForFancy = formatFpsArg(canvas.fps)
            for ((tIdx, ov) in fancyTexts.withIndex()) {
                val primaryArgb = runCatching {
                    val rgb = sanitizeColorHex(ov.colorHex).removePrefix("#").toInt(16)
                    (0xFF shl 24) or rgb
                }.getOrDefault(0xFFFFFFFF.toInt())
                val scaledFontPx = (ov.fontSize.toFloat() * (canvas.height.toFloat() / 720f)).coerceIn(16f, 220f)
                val maxW = (canvas.width * 0.88f).toInt().coerceAtLeast(64)
                val pngFile = File(ensureExportWorkDir(), "text_overlay_$tIdx.png")
                FancyTextSkiaRenderer.renderOverlayPng(
                    text = ov.text,
                    preset = FancyTextPreset.fromId(ov.presetId),
                    fontSizePx = scaledFontPx,
                    primaryColorArgb = primaryArgb,
                    bgAlpha = ov.bgAlpha,
                    maxWidthPx = maxW,
                ).use { rendered ->
                    if (rendered.pngBytes.isNotEmpty()) {
                        pngFile.writeBytes(rendered.pngBytes)
                        val effDur = minOf(ov.durationMillis, plan.filmMillis - ov.startAtMillis).coerceAtLeast(100L)
                        fancyTextFiles += ov to pngFile
                        fancyTextInputArgs += listOf(
                            "-f", "image2",
                            "-pattern_type", "none",
                            "-loop", "1",
                            "-framerate", fpsArgForFancy,
                            "-t", secondsOf(effDur),
                            "-i", pngFile.absolutePath,
                        )
                    }
                }
            }

            val useSkiaKaraokeSubtitles = cues.isNotEmpty() &&
                subtitleMode == "burn" &&
                KaraokeSubtitleStreamSession.shouldUseSkiaSubtitleStream(subtitleStyle)

            val extraInputsStart = pipBaseIndex + activePipSlices.size + (if (softSubtitle) 1 else 0)
            val danmakuOverlayInputIndex = extraInputsStart
            val fancyTextBaseIndex = extraInputsStart + (if (useSkiaDanmakuOverlay) 1 else 0)
            val karaokeInputIndex = fancyTextBaseIndex + fancyTextFiles.size

            var filterGraph = buildFilterGraph(plan, shapes, canvas, silentAudioIndex, lutFilesBySliceIndex)
            if (activePipSlices.isNotEmpty()) {
                filterGraph = appendPipOverlayFilters(filterGraph, activePipSlices, pipBaseIndex, canvas)
            }
            if (useSkiaDanmakuOverlay) {
                filterGraph = replaceLastTag(filterGraph, "[vout]", "[vbase]") +
                    ";[vbase][$danmakuOverlayInputIndex:v]overlay=0:0:format=auto:alpha=premultiplied:eof_action=pass[vout]"
            } else if (effectiveDanmakuFile != null) {
                filterGraph = replaceLastTag(filterGraph, "[vout]", "[vbase]") +
                    ";[vbase]${FFmpegEngine.assFilterFor(effectiveDanmakuFile)}[vout]"
            }

            if (classicAssTexts.isNotEmpty()) {
                val assText = formatTextOverlaysAss(classicAssTexts, canvas.width, canvas.height, plan.filmMillis)
                if (assText.contains("\nDialogue:")) {
                    val file = File.createTempFile("liverec-film-text-overlays-", ".ass").also {
                        textOverlayAssFile = it
                    }
                    file.writeText(assText, Charsets.UTF_8)
                    filterGraph = replaceLastTag(filterGraph, "[vout]", "[vtxtbase]") +
                        ";[vtxtbase]${FFmpegEngine.assFilterFor(file)}[vout]"
                }
            }

            if (fancyTextFiles.isNotEmpty()) {
                filterGraph = replaceLastTag(filterGraph, "[vout]", "[vftxtbase]")
                var prev = "[vftxtbase]"
                for ((idx, pair) in fancyTextFiles.withIndex()) {
                    val (ov, _) = pair
                    val inIdx = fancyTextBaseIndex + idx
                    val startSec = secondsOf(ov.startAtMillis)
                    val endSec = secondsOf(minOf(ov.endAtMillis, plan.filmMillis))
                    val kf = ov.keyframes
                    val hasXKf = kf.hasTrack(KeyframeProperty.OFFSET_X)
                    val hasYKf = kf.hasTrack(KeyframeProperty.OFFSET_Y)
                    val hasScaleKf = kf.hasTrack(KeyframeProperty.SCALE)
                    val hasRotKf = kf.hasTrack(KeyframeProperty.ROTATION)
                    val hasAnyKf = hasXKf || hasYKf || hasScaleKf || hasRotKf

                    val chain = ArrayList<String>(6)
                    chain += "format=rgba"
                    if (ov.opacity < 0.999f) {
                        chain += "colorchannelmixer=aa=${formatDecimalArg(ov.opacity.coerceIn(0f, 1f).toDouble())}"
                    }
                    if (hasScaleKf) {
                        val sExpr = KeyframeFfmpegCompiler.buildScalarExpression(kf.points(KeyframeProperty.SCALE), ov.scale, "t")
                        chain += "scale=w='min(${canvas.width * 2},max(2,2*trunc(iw*clip($sExpr,0.2,4)/2)))':h='min(${canvas.height * 2},max(2,2*trunc(ih*clip($sExpr,0.2,4)/2)))':eval=frame"
                    } else if (kotlin.math.abs(ov.scale - 1f) >= 0.001f) {
                        chain += "scale=w='max(2,2*trunc(iw*${formatDecimalArg(ov.scale.toDouble())}/2))':h='max(2,2*trunc(ih*${formatDecimalArg(ov.scale.toDouble())}/2))'"
                    }
                    if (hasRotKf) {
                        val rotExpr = KeyframeFfmpegCompiler.buildScalarExpression(kf.points(KeyframeProperty.ROTATION), ov.rotationDeg, "t")
                        chain += "rotate=a='($rotExpr)*PI/180':ow='2*ceil(hypot(iw,ih)/2)':oh='2*ceil(hypot(iw,ih)/2)':c=none"
                    } else if (kotlin.math.abs(ov.rotationDeg) >= 0.01f) {
                        val radArg = formatDecimalArg(ov.rotationDeg.toDouble() * Math.PI / 180.0)
                        chain += "rotate=$radArg:ow=rotw($radArg):oh=roth($radArg):c=none"
                    }
                    chain += "setpts=PTS-STARTPTS+$startSec/TB"
                    val label = "[ftxt$idx]"
                    val outLabel = if (idx == fancyTextFiles.lastIndex) "[vout]" else "[vftxt$idx]"
                    filterGraph += ";[$inIdx:v]${chain.joinToString(",")}$label"
                    val localT = "(t-$startSec)"
                    val xArg = if (hasXKf) {
                        "'W*clip(${KeyframeFfmpegCompiler.buildScalarExpression(kf.points(KeyframeProperty.OFFSET_X), ov.posX, localT)},0.05,0.95)-(w/2)'"
                    } else {
                        "${kotlin.math.round(canvas.width.toDouble() * ov.posX.toDouble()).toInt()}-(w/2)"
                    }
                    val yArg = if (hasYKf) {
                        "'H*clip(${KeyframeFfmpegCompiler.buildScalarExpression(kf.points(KeyframeProperty.OFFSET_Y), ov.posY, localT)},0.05,0.95)-(h/2)'"
                    } else {
                        "${kotlin.math.round(canvas.height.toDouble() * ov.posY.toDouble()).toInt()}-(h/2)"
                    }
                    val evalFlag = if (hasAnyKf) ":eval=frame" else ""
                    filterGraph += ";$prev${label}overlay=x=$xArg:y=$yArg$evalFlag:enable='between(t,$startSec,$endSec)':eof_action=pass$outLabel"
                    prev = outLabel
                }
            }

            val activeSubtitle: File? = when {
                cues.isEmpty() -> null
                subtitleMode == "soft" -> File.createTempFile("liverec-film-subtitles-", ".srt").also { file ->
                    subtitleFile = file
                    file.writeText(com.liverec.desktop.translate.formatSrt(cues), Charsets.UTF_8)
                }
                useSkiaKaraokeSubtitles -> {
                    val probeFontPx = (canvas.height.toFloat() * ((subtitleStyle?.sanitized()?.fontSizeSp ?: 16).toFloat() / 360f)).coerceIn(18f, 96f)
                    val probeStripH = ((kotlin.math.round(probeFontPx * 5.2f).toInt().coerceIn(120, canvas.height)) / 2) * 2
                    val probeAnchorY = canvas.height * ((subtitleStyle?.sanitized()?.posYPercent ?: 80) / 100f).coerceIn(0.08f, 0.94f)
                    val karaokeStripTopY = kotlin.math.round(probeAnchorY - probeStripH * 0.5f).toInt().coerceIn(0, (canvas.height - probeStripH).coerceAtLeast(0))
                    filterGraph = replaceLastTag(filterGraph, "[vout]", "[vksubbase]") +
                        ";[vksubbase][$karaokeInputIndex:v]overlay=0:$karaokeStripTopY:format=auto:alpha=premultiplied:eof_action=pass[vout]"
                    null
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
                val karaokeSession = if (useSkiaKaraokeSubtitles && subtitleStyle != null) {
                    KaraokeSubtitleStreamSession(
                        cues = cues,
                        style = subtitleStyle,
                        canvasWidth = canvas.width,
                        canvasHeight = canvas.height,
                        durationMillis = plan.filmMillis,
                        videoFps = canvas.fps,
                    )
                } else {
                    null
                }
                var abortRetryOnStuckWorker = false
                val okOrTimeout = try {
                    coroutineScope {
                        var attemptDone = false
                        val cancelWatch = if (overlaySession != null || karaokeSession != null) {
                            launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                                try {
                                    awaitCancellation()
                                } finally {
                                    if (!attemptDone) {
                                        overlaySession?.requestStop()
                                        karaokeSession?.requestStop()
                                    }
                                }
                            }
                        } else null
                        try {
                            val combinedExtraInputs = buildList {
                                addAll(overlaySession?.inputArgs.orEmpty())
                                addAll(fancyTextInputArgs)
                                addAll(karaokeSession?.inputArgs.orEmpty())
                            }
                            val args = buildExportArgs(
                                plan = plan,
                                shapes = shapes,
                                canvas = canvas,
                                encoder = encoder,
                                output = tmp,
                                filterScriptFile = filterFile,
                                subtitleFile = activeSubtitle,
                                subtitleMode = subtitleMode,
                                overlayInputArgs = combinedExtraInputs,
                                qualityCrf = canvasSettings.quality.crf,
                            )
                            withTimeoutOrNull(timeout) {
                                FFmpegEngine.execute(
                                    args = args,
                                    ffmpegBin = ffmpegBin,
                                    totalDurationMillis = plan.filmMillis,
                                    onProgress = { p -> onProgress(p.percentage) },
                                    onStderrTail = { tail -> lastErrorSummary = summarizeFfmpegError(tail) },
                                    workingDirectory = exportWorkDir,
                                )
                            }
                        } finally {
                            attemptDone = true
                            cancelWatch?.cancel()
                        }
                    }
                } finally {
                    karaokeSession?.closeAndAwait(3_000L)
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
            textOverlayAssFile?.delete()
            generatedDanmakuFile?.delete()
            exportWorkDir?.deleteRecursively()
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
