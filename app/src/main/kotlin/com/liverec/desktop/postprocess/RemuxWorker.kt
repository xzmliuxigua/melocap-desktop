package com.liverec.desktop.postprocess

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AtomicFiles
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.player.MediaInfo
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.recorder.Flv
import com.liverec.desktop.recorder.FlvFileInspection
import com.liverec.desktop.recorder.RecordingStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

internal data class RemuxCompatReport(
    val canCopyConcat: Boolean,
    val reason: String? = null,
    val hasVideo: Boolean = true,
    val hasAudio: Boolean = true,
    val targetWidth: Int = 1920,
    val targetHeight: Int = 1080,
    val targetFps: Double = 30.0,
    val segmentInfos: List<MediaInfo> = emptyList(),
    val needsStreamOrderNormalize: Boolean = false,
    val probeFailedReason: String? = null,
    val flvInspections: List<FlvFileInspection?> = emptyList(),
)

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

    internal fun normalizeFlvStreamOrderArgs(
        inputPath: String,
        outputPath: String,
        hasVideo: Boolean,
        hasAudio: Boolean,
    ): List<String> = buildList {
        add("-y")
        add("-i"); add(inputPath)
        if (hasVideo) {
            add("-map"); add("0:v:0")
        }
        if (hasAudio) {
            add("-map"); add("0:a:0")
        }
        add("-c"); add("copy")
        add("-f"); add("flv")
        add(outputPath)
    }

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

    internal fun reencodeConcatMp4Args(
        segments: List<File>,
        report: RemuxCompatReport,
        encoderArgs: List<String>,
        outputPath: String,
        segmentDurationsMs: List<Long> = emptyList(),
    ): List<String> {
        val evenWidth = (report.targetWidth.coerceAtLeast(2) and 1.inv()).coerceAtLeast(2)
        val evenHeight = (report.targetHeight.coerceAtLeast(2) and 1.inv()).coerceAtLeast(2)
        val clampedFps = report.targetFps.coerceIn(24.0, 60.0)
        val fpsText = String.format(Locale.US, "%.3f", clampedFps).trimEnd('0').trimEnd('.')

        val args = mutableListOf("-y")
        val filterParts = mutableListOf<String>()
        val concatInputs = StringBuilder()

        // 统一画布与音频格式：彻底解决跨段或段内 SPS/PPS、分辨率、编码器切换导致的绿屏/灰屏
        var inputIdx = 0
        for ((segIdx, seg) in segments.withIndex()) {
            val segInfo = report.segmentInfos.getOrNull(segIdx)
            val segHasVideo = segInfo?.hasVideo ?: report.hasVideo
            val segHasAudio = segInfo?.hasAudio ?: report.hasAudio
            val rawDurMs = segInfo?.durationMillis?.takeIf { it > 0L }
                ?: segmentDurationsMs.getOrElse(segIdx) { 0L }
            val segDurSec = (rawDurMs.coerceAtLeast(100L) / 1000.0)
            val durStr = String.format(Locale.US, "%.3f", segDurSec)

            val fileInputIdx = inputIdx++
            args += listOf("-i", seg.absolutePath)

            if (report.hasVideo) {
                val vLabel = "[v$segIdx]"
                if (segHasVideo) {
                    filterParts += "[$fileInputIdx:v:0]scale=$evenWidth:$evenHeight:force_original_aspect_ratio=decrease," +
                        "pad=$evenWidth:$evenHeight:(ow-iw)/2:(oh-ih)/2:black,setsar=1,fps=$fpsText," +
                        "format=yuv420p,setpts=PTS-STARTPTS$vLabel"
                } else {
                    val blankIdx = inputIdx++
                    args += listOf("-f", "lavfi", "-t", durStr, "-i", "color=c=black:s=${evenWidth}x${evenHeight}:r=$fpsText")
                    filterParts += "[$blankIdx:v:0]format=yuv420p,setpts=PTS-STARTPTS$vLabel"
                }
                concatInputs.append(vLabel)
            }

            if (report.hasAudio) {
                val aLabel = "[a$segIdx]"
                if (segHasAudio) {
                    filterParts += "[$fileInputIdx:a:0]aresample=48000:async=1," +
                        "aformat=sample_fmts=fltp:channel_layouts=stereo,asetpts=PTS-STARTPTS$aLabel"
                } else {
                    val nullIdx = inputIdx++
                    args += listOf("-f", "lavfi", "-t", durStr, "-i", "anullsrc=channel_layout=stereo:sample_rate=48000")
                    filterParts += "[$nullIdx:a:0]aformat=sample_fmts=fltp:channel_layouts=stereo,asetpts=PTS-STARTPTS$aLabel"
                }
                concatInputs.append(aLabel)
            }
        }

        val vOutCount = if (report.hasVideo) 1 else 0
        val aOutCount = if (report.hasAudio) 1 else 0
        val outMaps = buildString {
            if (report.hasVideo) append("[vout]")
            if (report.hasAudio) append("[aout]")
        }
        filterParts += "${concatInputs}concat=n=${segments.size}:v=$vOutCount:a=$aOutCount$outMaps"

        args += listOf("-filter_complex", filterParts.joinToString(";"))
        if (report.hasVideo) {
            args += listOf("-map", "[vout]")
            args += encoderArgs
        } else {
            args += "-vn"
        }
        if (report.hasAudio) {
            args += listOf("-map", "[aout]", "-c:a", "aac", "-b:a", "192k")
        } else {
            args += "-an"
        }
        args += listOf("-movflags", "+faststart", "-f", "mp4", outputPath)
        return args
    }

    internal fun inspectSegmentsForRemux(
        segments: List<File>,
        ffmpegBin: String,
    ): RemuxCompatReport {
        val flvInspections: List<FlvFileInspection?> = segments.map { seg ->
            if (seg.extension.equals("flv", ignoreCase = true)) Flv.inspectFlvFile(seg) else null
        }

        var mismatchReason: String? = null
        // 1. 检查单段内部是否有 SPS/PPS 或音频序列头中途变更（旧版断流混写或上游切编码）
        for ((idx, insp) in flvInspections.withIndex()) {
            if (insp != null && insp.hasInternalConfigChange) {
                mismatchReason = "分段 ${segments[idx].name} 内部存在视频/音频序列头变化"
                break
            }
        }

        // 2. 检查跨段 FLV 配置头是否严格字节一致
        if (mismatchReason == null && segments.size > 1) {
            val firstInsp = flvInspections.firstOrNull()
            if (firstInsp != null) {
                val refVideoCfg = firstInsp.distinctVideoConfigs.firstOrNull()
                val refAudioCfg = firstInsp.distinctAudioConfigs.firstOrNull()
                for (i in 1 until flvInspections.size) {
                    val cur = flvInspections[i] ?: continue
                    if (cur.hasVideo != firstInsp.hasVideo || cur.hasAudio != firstInsp.hasAudio) {
                        mismatchReason = "分段 ${segments[i].name} 音视频轨组合与首段不一致"
                        break
                    }
                    val curVCfg = cur.distinctVideoConfigs.firstOrNull()
                    if (firstInsp.hasVideo && (refVideoCfg == null || curVCfg == null || !refVideoCfg.contentEquals(curVCfg))) {
                        mismatchReason = "分段 ${segments[i].name} 视频解码配置（SPS/PPS）与首段不一致"
                        break
                    }
                    val curACfg = cur.distinctAudioConfigs.firstOrNull()
                    if (firstInsp.hasAudio && (refAudioCfg == null || curACfg == null || !refAudioCfg.contentEquals(curACfg))) {
                        mismatchReason = "分段 ${segments[i].name} 音频解码配置与首段不一致"
                        break
                    }
                }
            }
        }

        // 3. 当需要跨段复核或已经确认需重编码时，读取流元数据以验证分辨率/编码、流顺序并确定重编码画布
        val needProbe = segments.size > 1 || mismatchReason != null
        val infos = if (needProbe) {
            segments.map { seg ->
                var info = MediaProbe.probeStreamsOnly(seg, ffmpegBin)
                if (!info.hasVideo && !info.hasAudio && seg.length() > 0L) {
                    MediaProbe.invalidate(seg)
                    info = MediaProbe.probeStreamsOnly(seg, ffmpegBin)
                }
                info
            }
        } else {
            emptyList()
        }

        // 防黑屏静音护盾：探测失败/超时绝不允许把有效非空分段当成“无音视频”用黑屏静音替代
        if (needProbe) {
            for (i in segments.indices) {
                val info = infos[i]
                val seg = segments[i]
                val insp = flvInspections.getOrNull(i)
                if (!info.hasVideo && !info.hasAudio && (insp?.let { it.hasVideo || it.hasAudio } == true || seg.length() > 0L)) {
                    val failMsg = "分段 ${seg.name} 媒体探测失败或超时，中止合并以防生成黑屏静音文件"
                    val hasVideoAny = infos.any { it.hasVideo } || flvInspections.any { it?.hasVideo == true }
                    val hasAudioAny = infos.any { it.hasAudio } || flvInspections.any { it?.hasAudio == true }
                    return RemuxCompatReport(
                        canCopyConcat = false,
                        reason = "分段 ${seg.name} 媒体探测失败或超时",
                        probeFailedReason = failMsg,
                        hasVideo = hasVideoAny,
                        hasAudio = hasAudioAny,
                        segmentInfos = infos,
                        flvInspections = flvInspections,
                    )
                }
            }
        }

        if (mismatchReason == null && infos.size > 1) {
            val ref = infos.first()
            for (i in 1 until infos.size) {
                val cur = infos[i]
                if (cur.hasVideo != ref.hasVideo || cur.hasAudio != ref.hasAudio) {
                    mismatchReason = "分段 ${segments[i].name} 音视频流数量不一致"
                    break
                }
                if (ref.hasVideo && (
                        !cur.videoCodec.equals(ref.videoCodec, ignoreCase = true) ||
                            cur.width != ref.width ||
                            cur.height != ref.height ||
                            (ref.pixelFormat.isNotEmpty() && cur.pixelFormat.isNotEmpty() && cur.pixelFormat != ref.pixelFormat)
                        )
                ) {
                    mismatchReason = "分段 ${segments[i].name} 视频参数变化（${ref.videoCodec} ${ref.width}x${ref.height} → ${cur.videoCodec} ${cur.width}x${cur.height}）"
                    break
                }
                if (ref.hasAudio && (
                        !cur.audioCodec.equals(ref.audioCodec, ignoreCase = true) ||
                            (ref.audioSampleRate > 0 && cur.audioSampleRate > 0 && cur.audioSampleRate != ref.audioSampleRate) ||
                            (ref.audioChannels > 0 && cur.audioChannels > 0 && cur.audioChannels != ref.audioChannels)
                        )
                ) {
                    mismatchReason = "分段 ${segments[i].name} 音频参数变化（${ref.audioCodec} ${ref.audioSampleRate}Hz/${ref.audioChannels}ch → ${cur.audioCodec} ${cur.audioSampleRate}Hz/${cur.audioChannels}ch）"
                    break
                }
            }
        }

        // 检测跨段轨道顺序倒置（例如首段 audio=0/video=1，次段 video=0/audio=1）
        var needsStreamOrderNormalize = false
        if (mismatchReason == null && segments.size > 1 && infos.size == segments.size) {
            val ref = infos.first()
            val refOrder = flvInspections.firstOrNull()?.streamOrder.orEmpty()
            for (i in 1 until segments.size) {
                val cur = infos[i]
                val indexOrderDiffers = (ref.videoStreamIndex >= 0 && cur.videoStreamIndex >= 0 && cur.videoStreamIndex != ref.videoStreamIndex) ||
                    (ref.audioStreamIndex >= 0 && cur.audioStreamIndex >= 0 && cur.audioStreamIndex != ref.audioStreamIndex)
                val flvOrder = flvInspections.getOrNull(i)?.streamOrder.orEmpty()
                val flvOrderDiffers = refOrder.length >= 2 && flvOrder.length >= 2 && flvOrder != refOrder
                if (indexOrderDiffers || flvOrderDiffers) {
                    needsStreamOrderNormalize = true
                    break
                }
            }
        }

        val hasVideo = infos.any { it.hasVideo } || flvInspections.any { it?.hasVideo == true }
        val hasAudio = infos.any { it.hasAudio } || flvInspections.any { it?.hasAudio == true }
        val maxVideoInfo = infos.filter { it.hasVideo && it.width > 0 && it.height > 0 }
            .maxByOrNull { it.width.toLong() * it.height.toLong() }
        val targetWidth = maxVideoInfo?.width ?: 1920
        val targetHeight = maxVideoInfo?.height ?: 1080
        val targetFps = maxVideoInfo?.fps?.takeIf { it in 1.0..120.0 } ?: 30.0

        return RemuxCompatReport(
            canCopyConcat = mismatchReason == null,
            reason = mismatchReason,
            hasVideo = hasVideo,
            hasAudio = hasAudio,
            targetWidth = targetWidth,
            targetHeight = targetHeight,
            targetFps = targetFps,
            segmentInfos = infos,
            needsStreamOrderNormalize = needsStreamOrderNormalize,
            flvInspections = flvInspections,
        )
    }

    internal fun isRemuxOutputHealthy(
        outputInfo: MediaInfo,
        expectVideo: Boolean,
        expectedTotalDurationMillis: Long,
    ): Boolean {
        if (outputInfo.durationMillis <= 0L) return false
        if (expectVideo && !outputInfo.hasVideo) return false
        if (!outputInfo.hasVideo && !outputInfo.hasAudio) return false
        // 检测整体输出截断（覆盖纯音频流及容器未写流级 videoDurationMillis 的场景）
        if (expectedTotalDurationMillis > 10_000L &&
            outputInfo.durationMillis < (expectedTotalDurationMillis * 80L) / 100L
        ) {
            return false
        }
        // 检测视频轨被截断而音频轨继续（典型绿屏/停帧/丢第二段症状）
        if (expectVideo && outputInfo.videoDurationMillis > 0L) {
            if (outputInfo.audioDurationMillis > 10_000L &&
                outputInfo.videoDurationMillis < (outputInfo.audioDurationMillis * 85L) / 100L
            ) {
                return false
            }
            if (expectedTotalDurationMillis > 10_000L &&
                outputInfo.videoDurationMillis < (expectedTotalDurationMillis * 80L) / 100L
            ) {
                return false
            }
        }
        return true
    }

    private suspend fun resolveReencodeCandidates(
        ffmpegBin: String,
        hasVideo: Boolean,
    ): List<GpuEncoder> {
        if (!hasVideo) return listOf(GpuEncoder.CPU)
        val hwPref = com.liverec.desktop.monitor.MonitorHost.currentConfigOrNull()
            ?.hardwareAcceleration
            ?.trim()
            ?.lowercase(Locale.ROOT)
            ?: "auto"
        val preferred = when (hwPref) {
            "none", "cpu" -> GpuEncoder.CPU
            "nvenc" -> GpuEncoder.NVENC
            "qsv" -> GpuEncoder.QSV
            "amf" -> GpuEncoder.AMF
            else -> FFmpegEngine.detectEncoder(ffmpegBin)
        }
        return if (preferred == GpuEncoder.CPU) listOf(GpuEncoder.CPU) else listOf(preferred, GpuEncoder.CPU)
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
        val metaSpanByName = meta?.segments?.associate { it.name to it.durationMillis }.orEmpty()
        val segmentDurationsMs = segments.map { seg ->
            metaSpanByName[seg.name]?.takeIf { it > 0L }
                ?: Flv.probeFlvDurationMillis(seg).takeIf { it > 0L }
                ?: FFmpegEngine.probeDurationMillis(seg, ffmpegBin)
        }
        // 转封装自身预期时长以现存分段实测之和为准，避免单段丢失或旧元数据偏大时误杀正常抢救；
        // 删源保护仍由 ConversionController 按 meta.durationMillis 90% 严格把关。
        val totalDurationMillis = segmentDurationsMs.sum().takeIf { it > 0L }
            ?: (meta?.durationMillis ?: 0L)

        var compat = inspectSegmentsForRemux(segments, ffmpegBin)
        if (compat.probeFailedReason != null) {
            AppLog.e(TAG, compat.probeFailedReason!!)
            return@withContext null
        }
        val concatListFile = File(sessionDir, "concat_list.$nonce.txt")
        val tempNormalizedFiles = mutableListOf<File>()

        suspend fun runNormalizedReencode(): Boolean {
            // 单段直拷快速路径跳过流探测，触发重编码前补跑一次流探测以保真竖屏/高刷/2K/4K 画布
            val effectiveCompat = if (compat.segmentInfos.isEmpty()) {
                val probedInfos = segments.map { seg ->
                    var info = MediaProbe.probeStreamsOnly(seg, ffmpegBin)
                    if (!info.hasVideo && !info.hasAudio && seg.length() > 0L) {
                        MediaProbe.invalidate(seg)
                        info = MediaProbe.probeStreamsOnly(seg, ffmpegBin)
                    }
                    info
                }
                val failedIdx = segments.indices.firstOrNull { i ->
                    !probedInfos[i].hasVideo && !probedInfos[i].hasAudio && segments[i].length() > 0L
                }
                if (failedIdx != null) {
                    AppLog.e(TAG, "分段 ${segments[failedIdx].name} 媒体探测失败或超时，中止重编码合并以防生成黑屏静音文件")
                    return false
                }
                val maxVideo = probedInfos.filter { it.hasVideo && it.width > 0 && it.height > 0 }
                    .maxByOrNull { it.width.toLong() * it.height.toLong() }
                compat.copy(
                    hasVideo = probedInfos.any { it.hasVideo } || compat.hasVideo,
                    hasAudio = probedInfos.any { it.hasAudio } || compat.hasAudio,
                    targetWidth = maxVideo?.width ?: compat.targetWidth,
                    targetHeight = maxVideo?.height ?: compat.targetHeight,
                    targetFps = maxVideo?.fps?.takeIf { it in 1.0..120.0 } ?: compat.targetFps,
                    segmentInfos = probedInfos,
                ).also { compat = it }
            } else {
                val failedIdx = segments.indices.firstOrNull { i ->
                    val info = compat.segmentInfos.getOrNull(i)
                    info != null && !info.hasVideo && !info.hasAudio && segments[i].length() > 0L
                }
                if (failedIdx != null) {
                    AppLog.e(TAG, "分段 ${segments[failedIdx].name} 媒体探测失败或超时，中止重编码合并以防生成黑屏静音文件")
                    return false
                }
                compat
            }

            val candidates = resolveReencodeCandidates(ffmpegBin, effectiveCompat.hasVideo)
            for (encoder in candidates) {
                if (tmpMp4.exists()) tmpMp4.delete()
                val reArgs = reencodeConcatMp4Args(
                    segments = segments,
                    report = effectiveCompat,
                    encoderArgs = if (effectiveCompat.hasVideo) encoder.encoderArgs() else emptyList(),
                    outputPath = tmpMp4.absolutePath,
                    segmentDurationsMs = segmentDurationsMs,
                )
                AppLog.i(TAG, "执行归一化重编码合并（${encoder.displayName}）：${segments.size} 段 → ${targetMp4.name}")
                val ok = FFmpegEngine.execute(
                    args = reArgs,
                    ffmpegBin = ffmpegBin,
                    totalDurationMillis = totalDurationMillis,
                    onProgress = { progress -> onProgress(progress.percentage) },
                )
                if (ok && tmpMp4.exists() && tmpMp4.length() > 0L) return true
                AppLog.w(TAG, "编码器 ${encoder.displayName} 归一化合并失败，尝试回退")
            }
            return false
        }

        try {
            var produced = false
            var usedCopy = false
            if (compat.canCopyConcat) {
                var streamNormalizeFailed = false
                val concatFiles: List<File> = if (segments.size > 1 && compat.needsStreamOrderNormalize) {
                    AppLog.w(TAG, "检测到跨段音视频流序号不一致，先执行无损流序号归一化（0:v / 1:a）再拼接")
                    val normalized = ArrayList<File>(segments.size)
                    for ((idx, seg) in segments.withIndex()) {
                        val info = compat.segmentInfos.getOrNull(idx)
                        val flvOrder = compat.flvInspections.getOrNull(idx)?.streamOrder.orEmpty()
                        val alreadyCanonical = when {
                            compat.hasVideo && compat.hasAudio ->
                                (info == null || (info.videoStreamIndex == 0 && info.audioStreamIndex == 1)) &&
                                    (flvOrder.length < 2 || flvOrder == "VA")
                            compat.hasVideo -> info == null || info.videoStreamIndex == 0
                            compat.hasAudio -> info == null || info.audioStreamIndex == 0
                            else -> true
                        }
                        if (alreadyCanonical) {
                            normalized += seg
                        } else {
                            val normFile = File(sessionDir, "norm_${nonce}_$idx.flv.tmp")
                            tempNormalizedFiles += normFile
                            val normOk = FFmpegEngine.execute(
                                args = normalizeFlvStreamOrderArgs(
                                    inputPath = seg.absolutePath,
                                    outputPath = normFile.absolutePath,
                                    hasVideo = compat.hasVideo,
                                    hasAudio = compat.hasAudio,
                                ),
                                ffmpegBin = ffmpegBin,
                            ) && normFile.isFile && normFile.length() > 0L
                            if (!normOk) {
                                AppLog.w(TAG, "分段 ${seg.name} 无损流序号归一化失败，回退归一化重编码合并")
                                streamNormalizeFailed = true
                                break
                            }
                            normalized += normFile
                        }
                    }
                    normalized
                } else {
                    segments
                }

                if (streamNormalizeFailed) {
                    produced = runNormalizedReencode()
                    usedCopy = false
                } else {
                    val copyArgs = if (concatFiles.size == 1) {
                        mp4Args(concatFiles.first().absolutePath, tmpMp4.absolutePath)
                    } else {
                        val content = buildString {
                            concatFiles.forEachIndexed { idx, file ->
                                val escaped = file.absolutePath.replace("\\", "/").replace("'", "'\\''")
                                append("file '").append(escaped).append("'\n")
                                // 仅在 session.json 记录了精确分段跨度时写入 duration，避免缺元数据少一帧引发 DTS 警告
                                val exactMetaSpanMs = metaSpanByName[segments[idx].name] ?: 0L
                                if (exactMetaSpanMs > 0L) {
                                    append("duration ").append(String.format(Locale.US, "%.3f", exactMetaSpanMs / 1000.0)).append('\n')
                                }
                            }
                        }
                        AtomicFiles.writeTextAtomic(concatListFile, content, Charsets.UTF_8)
                        concatMp4Args(concatListFile.absolutePath, tmpMp4.absolutePath)
                    }
                    produced = FFmpegEngine.execute(
                        args = copyArgs,
                        ffmpegBin = ffmpegBin,
                        totalDurationMillis = totalDurationMillis,
                        onProgress = { progress -> onProgress(progress.percentage) },
                    ) && tmpMp4.exists() && tmpMp4.length() > 0L
                    usedCopy = produced

                    // 无损直拷直接失败，或产物健康校验异常时，自动回退归一化重编码
                    if (!produced) {
                        AppLog.w(TAG, "无损转封装命令未产出有效文件，自动改走归一化重编码合并")
                        produced = runNormalizedReencode()
                        usedCopy = false
                    } else {
                        val outInfo = MediaProbe.probeStreamsOnly(tmpMp4, ffmpegBin)
                        if (!isRemuxOutputHealthy(outInfo, compat.hasVideo, totalDurationMillis)) {
                            AppLog.w(
                                TAG,
                                "无损转封装产物校验异常（videoDur=${outInfo.videoDurationMillis}ms, " +
                                    "audioDur=${outInfo.audioDurationMillis}ms, total=${outInfo.durationMillis}ms, " +
                                    "expected=${totalDurationMillis}ms），自动改走归一化重编码合并",
                            )
                            produced = runNormalizedReencode()
                            usedCopy = false
                        }
                    }
                }
            } else {
                AppLog.w(
                    TAG,
                    "检测到分段编码参数不一致（${compat.reason}），跳过直接拷贝改走归一化重编码以防绿屏/灰屏",
                )
                produced = runNormalizedReencode()
            }

            if (produced && tmpMp4.exists() && tmpMp4.length() > 0L) {
                val finalProbe = MediaProbe.probeStreamsOnly(tmpMp4, ffmpegBin)
                if (!isRemuxOutputHealthy(finalProbe, compat.hasVideo, totalDurationMillis)) {
                    AppLog.e(
                        TAG,
                        "最终 MP4 产物校验未通过（hasVideo=${finalProbe.hasVideo}, videoDur=${finalProbe.videoDurationMillis}ms, " +
                            "audioDur=${finalProbe.audioDurationMillis}ms, total=${finalProbe.durationMillis}ms），拒绝发布破损文件",
                    )
                    return@withContext null
                }
                if (AtomicFiles.promoteTemp(tmpMp4, targetMp4, replaceExisting = true)) {
                    MediaProbe.invalidate(targetMp4)
                    SessionMediaTimeline.syncMergedVideo(targetMp4.parentFile, targetMp4) { seg ->
                        MediaProbe.probe(seg, ffmpegBin).durationMillis
                    }
                    val modeText = if (usedCopy) "无损转封装" else "归一化重编码合并"
                    AppLog.i(TAG, "${modeText} MP4 成功：${targetMp4.name} (${RecordingStorage.formatSize(targetMp4.length())})")
                    return@withContext targetMp4
                } else {
                    AppLog.e(TAG, "临时文件原子替换失败：${tmpMp4.name}")
                }
            }
            null
        } finally {
            if (concatListFile.exists()) concatListFile.delete()
            tempNormalizedFiles.forEach { if (it.exists()) it.delete() }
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
