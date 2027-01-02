package com.liverec.desktop.editing

import java.io.File

/**
 * 一个剪辑项目「导出时要读哪些文件的哪一段」—— 这个决定**全仓库只有这一份**。
 *
 * ## 为什么它必须是不碰外部世界的纯函数
 *
 * 用户要的剪辑专区能跨场次拼片段，所以一段素材可能是「一场录制里的
 * 第 3 个和第 4 个分段各取半截」。这件事算错的表现是**成片里画面错位**
 *（第二段接在第一段还没播完的地方），而它的验证成本极高：
 * 录一场、剪一段、导出、再一帧一帧看。
 *
 * 抽成纯函数之后，那些边界（跨分段、正好落在分段边界、素材短了、素材没了）
 * 就都能在 JVM 上反复跑。`FilmExporter` 那边只负责把这里算出来的东西
 * 翻译成 FFmpeg 参数，它**不自己算第二遍位置**。
 *
 * ## 三条不许商量的规则
 *
 * 1. **素材整个找不到 ⟹ 整个项目不给导出**（[ExportPlan.Blocked]），并且点名是第几段。
 *    只把坏的那段跳过去看起来更「友好」，但用户拿到的是一个**悄悄短了一截**的成片。
 * 2. **要的区间超出素材 ⟹ 截断，但一定留下一句人话**（[ExportPlan.Ready.notes]）。
 *    截断本身没法避免（素材就那么多），静默才是问题。
 * 3. **不跨素材换算坐标**。项目里存的是「在**那份素材自己的**时间轴上从哪到哪」。
 *    唯一的换算是把**整场坐标**拆成「第几个分段 + 段内偏移」。
 */

/**
 * 一份素材在磁盘上的样子：能用的几段，按它们在那份素材时间轴上的先后排好。
 *
 * [MaterialPart.startMillis] / [MaterialPart.endMillis] 是**那份素材的**坐标 ——
 * 对一场录制来说是整场坐标，对一个单独的文件来说就是从 0 开始。
 */
data class ClipMaterial(
    val parts: List<MaterialPart>,
    /** 这份素材能不能直接定位。转好的 MP4 能；直播录下来的分段 FLV 不能。 */
    val seekable: Boolean = true,
    /**
     * 这份素材里有没有画面。
     *
     * 纯音频（导入的 mp3/m4a）不能单独成片：`concat=v=1` 要每一路都有视频流，
     * 否则 FFmpeg 报的是「所有编码通道都没能产出可用的文件」—— 跟纯音频毫无关系。
     * 默认 `true`：已知的录制产物都带画面，不让旧调用点都去补参数。
     */
    val hasVideo: Boolean = true,
    /** 这份素材里有没有音轨。独立音频轨据此拒绝无音轨/损坏文件。 */
    val hasAudio: Boolean = true,
)

/**
 * 素材里连续的一段。
 *
 * [endMillis] 允许是 `Long.MAX_VALUE`（长度未知的外部素材）：那种素材不设上界。
 * **不能**改成 `startMillis + durationMillis` 再加，那样一减一加就溢出了。
 */
data class MaterialPart(
    val file: File,
    val startMillis: Long,
    val endMillis: Long,
    val mediaOffsetMillis: Long = 0L,
)

/**
 * 成片时间轴上的一小截：从 [file] 的 [inMillis] 到 [outMillis]（**文件自己的**坐标），
 * 摆在成片的 [atMillis] 处。
 *
 * @property isStill 这是一张**静止的图片**。图片没有「文件自己的时间轴」这回事 ——
 *   它那张纸上的 [inMillis] 永远是 0，[outMillis] 是**用户选的显示时长**。
 *   这个标记一路上要带到 FFmpeg 那里：给它一个裁剪区间的话，它会拿着一张图去
 *   找「第 3 秒那一帧」，报出来的错跟「这是一张图」毫无关系。
 */
data class ExportSlice(
    val file: File,
    val inMillis: Long,
    val outMillis: Long,
    val atMillis: Long,
    val isStill: Boolean = false,
    val volume: Float = ClipProject.DEFAULT_VOLUME,
    val muted: Boolean = false,
    val speed: Float = ClipProject.DEFAULT_SPEED,
    val reversed: Boolean = false,
    val disabled: Boolean = false,
    val fadeInMillis: Long = 0L,
    val fadeOutMillis: Long = 0L,
    val audioFadeInMillis: Long = 0L,
    val audioFadeOutMillis: Long = 0L,
    val transform: ClipTransformSettings = ClipTransformSettings(),
    val colorAdjust: ClipColorAdjust = ClipColorAdjust(),
    /** 仅挂在所属片段最后一张切片上的段尾转场（指向下一可用片段）。 */
    val transitionOut: ClipTransition? = null,
    val audioEnhance: ClipAudioEnhance = ClipAudioEnhance(),
    val keyframes: ClipKeyframes = ClipKeyframes.EMPTY,
    val speedCurve: ClipSpeedCurve? = null,
    val resolvedLutFile: File? = null,
) {
    val sourceDurationMillis: Long get() = (outMillis - inMillis).coerceAtLeast(0L)
    val durationMillis: Long
        get() = if (isStill) {
            sourceDurationMillis
        } else {
            speedCurve?.outputDurationMillis(sourceDurationMillis)
                ?: scaledDurationMillis(sourceDurationMillis, speed)
        }
}

/**
 * 导出计划：要么能导（[Ready]），要么有拦得住的问题（[Blocked]）。
 *
 * 做成两态而不是「一个切片列表 + 一堆警告」，是为了让**调用方不得不处理**被拦下的情况：
 * 一个只有列表的返回值，界面很容易在列表为空时画出一个「导出成功，0 秒」。
 *
 * [Ready.slices] 保证非空 —— 一个切片都算不出来时返回的是 [Blocked]。
 */
/**
 * 独立音频 / BGM 轨上的一段导出切片：从 [file] 的 [inMillis]..[outMillis]
 * 混音摆在成片时间轴的 [atMillis] 处（已在规划阶段裁齐至 `filmMillis` 内）。
 */
data class ExportAudioSlice(
    val file: File,
    val inMillis: Long,
    val outMillis: Long,
    val atMillis: Long,
    val volume: Float = ClipProject.DEFAULT_VOLUME,
    val muted: Boolean = false,
    val fadeInMillis: Long = 0L,
    val fadeOutMillis: Long = 0L,
    val disabled: Boolean = false,
    val audioEnhance: ClipAudioEnhance = ClipAudioEnhance(),
    val keyframes: ClipKeyframes = ClipKeyframes.EMPTY,
    val ducking: ClipAudioDucking = ClipAudioDucking(),
) {
    val durationMillis: Long get() = (outMillis - inMillis).coerceAtLeast(0L)
}

/** 独立画中画 / 图片 / 贴纸叠加层的导出切片。 */
data class ExportPipSlice(
    val file: File,
    val startAtMillis: Long,
    val durationMillis: Long,
    val posX: Float = 0.82f,
    val posY: Float = 0.2f,
    val scale: Float = 0.28f,
    val opacity: Float = 1f,
    val isStill: Boolean = false,
    val rotationDeg: Float = 0f,
    val keyframes: ClipKeyframes = ClipKeyframes.EMPTY,
)

sealed interface ExportPlan {
    data class Ready(
        /** 画面那条轨，按顺序摆好。成片的长度由它定。 */
        val slices: List<ExportSlice>,
        val notes: List<String>,
        /**
         * 成片的总时长（毫秒）。
         *
         * 直接用它做 FFmpeg 的 `totalDurationMillis`，进度条才不会超过 100%。
         */
        val filmMillis: Long,
        /**
         * 这一趟大概要占多少磁盘，给开工前的空间判定用。
         *
         * 按「真读到的时长 / 这份素材自己的时长 × 文件大小」逐片估。
         * **长度未知的素材整份算进去** —— 宁可高估。
         */
        val estimatedBytes: Long,
        /** 独立音频 / BGM 轨导出切片（按时间轴混音叠加在主轨声音上）。 */
        val audioSlices: List<ExportAudioSlice> = emptyList(),
        /** 独立画中画 / 贴纸 / 水印叠加层切片（位于主轨与弹幕字幕之间）。 */
        val pipSlices: List<ExportPipSlice> = emptyList(),
        /** 独立自由文字 / 标题 / 水印叠加层（导出期经 ASS 烧录）。 */
        val textOverlays: List<ClipTextOverlay> = emptyList(),
    ) : ExportPlan

    data class Blocked(val problems: List<String>) : ExportPlan
}

/**
 * 把项目翻译成一串「读哪个文件的哪一段」。
 *
 * [materialOf] 是素材解析器：给它一个来源，它去磁盘上找。找不到返回 `null`
 *（那一场录制被删了、外部文件被移走了）。做成参数而不是在这里直接读盘，
 * 是为了这一层保持纯洁、能在 JVM 上测。
 */
fun planExport(
    project: ClipProject,
    materialOf: (ClipSource) -> ClipMaterial?,
): ExportPlan = planExport(project = project, materialOf = materialOf, includeDisabled = false)

fun planExport(
    project: ClipProject,
    materialOf: (ClipSource) -> ClipMaterial?,
    includeDisabled: Boolean,
    lutFileOf: (String) -> File? = { null },
): ExportPlan {
    if (project.segments.isEmpty()) {
        return ExportPlan.Blocked(listOf("这个剪辑还没有素材，先加几段再导出"))
    }

    val slices = ArrayList<ExportSlice>()
    val notes = ArrayList<String>()
    val problems = ArrayList<String>()
    var at = 0L
    var slow = false
    var estimated = 0L
    var skippedDisabled = 0

    for ((index, segment) in project.segments.withIndex()) {
        if (!includeDisabled && segment.disabled) {
            // 与 UI/预览一致：跳过隐藏段时清除前段挂起的转场，避免静默把转场接到下下段。
            if (slices.isNotEmpty() && slices.last().transitionOut != null) {
                slices[slices.lastIndex] = slices.last().copy(transitionOut = null)
            }
            skippedDisabled++
            continue
        }
        val who = "第 ${index + 1} 段"
        val material = materialOf(segment.source)
        val parts = material.usableParts()

        // 图片走的是另一条路：它没有「素材的第几秒到第几秒」这回事，
        // 占的时间由用户加图片时定（`Still.durationMillis`）
        if (segment is ClipSegment.Still) {
            val file = parts.firstOrNull()?.file
            if (file == null) {
                problems += "$who：这张图片找不到了（可能被删掉了）"
                continue
            }
            estimated += file.length().coerceAtLeast(0L)
            val cleanColor = sanitizeClipColorAdjust(segment.colorAdjust)
            val lutFile = cleanColor.lutRef?.let(lutFileOf)
            slices += ExportSlice(
                file = file,
                inMillis = 0L,
                outMillis = segment.durationMillis,
                atMillis = at,
                isStill = true,
                disabled = segment.disabled,
                transform = sanitizeClipTransform(segment.transform),
                colorAdjust = cleanColor,
                transitionOut = sanitizeClipTransition(segment.transitionOut),
                keyframes = segment.keyframes.sanitized(segment.durationMillis),
                resolvedLutFile = lutFile,
            )
            at += segment.durationMillis
            continue
        }

        val video = segment as ClipSegment.Video
        if (material?.seekable == false) slow = true

        // 纯音频素材：再往下走只会在 FFmpeg 那里报一句跟音频毫无关系的错。
        // 它不是「找不到」，所以要单独说清楚
        if (material != null && !material.hasVideo) {
            problems += "$who：这份素材只有声音，没有画面（纯音频不能单独成片）"
            continue
        }

        // 时长为零的分段（索引建不出来、文件被截断）在时间轴上不占位置
        if (parts.isEmpty()) {
            problems += "$who：素材找不到了（那场录制可能已经被删掉）"
            continue
        }

        val cleanVideoColor = sanitizeClipColorAdjust(video.colorAdjust)
        val cut = cutMaterial(
            parts = parts,
            inMillis = video.inMillis,
            outMillis = video.outMillis,
            atMillis = at,
            volume = sanitizeVolume(video.volume),
            muted = video.muted,
            speed = sanitizeSpeed(video.speed),
            reversed = video.reversed,
            disabled = video.disabled,
            fadeInMillis = video.fadeInMillis,
            fadeOutMillis = video.fadeOutMillis,
            audioFadeInMillis = video.audioFadeInMillis,
            audioFadeOutMillis = video.audioFadeOutMillis,
            transform = sanitizeClipTransform(video.transform),
            colorAdjust = cleanVideoColor,
            transitionOut = sanitizeClipTransition(video.transitionOut),
            audioEnhance = video.audioEnhance.sanitized(),
            keyframes = video.keyframes,
            speedCurve = video.speedCurve?.sanitized(),
            resolvedLutFile = cleanVideoColor.lutRef?.let(lutFileOf),
        )
        // 一片都没切出来：用户标的那一段整个落在素材外面了。
        // 给它硬凑一片出来就是凭空造画面
        if (cut.producedSourceMillis == 0L) {
            problems += "$who：要的那一段在这份素材里没有（素材比它短）"
            continue
        }
        if (cut.producedSourceMillis < video.sourceDurationMillis) {
            val maxPartEnd = parts.maxOf { it.endMillis }
            val hasTailTruncation = video.outMillis > maxPartEnd
            val expectedWithinMax = (minOf(video.outMillis, maxPartEnd) - video.inMillis).coerceAtLeast(0L)
            val hasInternalGap = cut.producedSourceMillis < expectedWithinMax
            notes += when {
                hasInternalGap && hasTailTruncation ->
                    "$who：包含已删除分段且超出素材末尾，已跳过缺失部分并截断至末尾"
                hasInternalGap ->
                    "$who：中间包含已删除分段，导出时已自动跳过缺失片段"
                else ->
                    "$who：比素材长，只取到了素材的末尾"
            }
        }
        slices += cut.slices
        estimated += cut.bytes
        at += cut.producedOutputMillis
    }

    if (problems.isNotEmpty()) return ExportPlan.Blocked(problems)
    if (slices.isEmpty()) {
        val message = if (skippedDisabled > 0 && skippedDisabled == project.segments.size) {
            "所有片段均已禁用，请至少启用一个片段后再导出"
        } else {
            "这个剪辑算不出任何可导出的画面"
        }
        return ExportPlan.Blocked(listOf(message))
    }

    // 走慢路那句话**只说一次**，不按段重复：「每一段都慢」不是更多信息。
    // 桌面端这里实际走不到（桌面用 ffprobe 量分段，不会因为 FLV 不可 seek 而变慢），
    // 但保留这个标志以后换引擎时不得丢掉。
    if (slow) {
        notes += "有几段素材是还没转过 MP4 的分段，导出会慢很多"
    }

    val audioSlices = ArrayList<ExportAudioSlice>(project.audioSegments.size)
    var audioTrimmedCount = 0
    var audioSkippedCount = 0
    for ((audioIdx, rawAudio) in project.audioSegments.withIndex()) {
        val audio = sanitizeClipAudioSegment(rawAudio) ?: continue
        if (!includeDisabled && audio.disabled) continue
        if (!includeDisabled && (audio.muted || !audio.keyframes.hasNonZeroVolume(audio.volume))) continue
        if (audio.startAtMillis >= at) {
            audioSkippedCount++
            continue
        }
        val audioMaterial = materialOf(audio.source)
        val audioParts = audioMaterial.usableParts()
        if (audioParts.isEmpty() || audioMaterial?.hasAudio == false) {
            notes += "第 ${audioIdx + 1} 段音频不可用或无音轨，导出时已跳过"
            continue
        }
        // 遍历全部重叠分片，确保从多段 FLV 录播中「分离音频」时不丢后续分片。
        val maxByFilm = audio.inMillis + (at - audio.startAtMillis)
        val effectiveEndWanted = minOf(audio.outMillis, maxByFilm)
        if (effectiveEndWanted <= audio.inMillis) {
            audioSkippedCount++
            continue
        }
        val partSlices = ArrayList<ExportAudioSlice>(audioParts.size)
        var cursorAt = audio.startAtMillis
        var producedDur = 0L
        for (part in audioParts) {
            val partEnd = if (part.endMillis == UNKNOWN_MATERIAL_MILLIS) effectiveEndWanted else minOf(effectiveEndWanted, part.endMillis)
            val start = maxOf(audio.inMillis, part.startMillis)
            val end = partEnd
            if (end <= start) continue
            val segDur = end - start
            estimated += part.estimatedBytesFor(segDur)
            val subKf = if (audio.keyframes.isEmpty) ClipKeyframes.EMPTY else {
                audio.keyframes.trimRange(producedDur, segDur)
            }
            partSlices += ExportAudioSlice(
                file = part.file,
                inMillis = part.mediaOffsetMillis + (start - part.startMillis).coerceAtLeast(0L),
                outMillis = part.mediaOffsetMillis + (end - part.startMillis).coerceAtLeast(0L),
                atMillis = cursorAt,
                volume = audio.volume,
                muted = audio.muted,
                fadeInMillis = 0L,
                fadeOutMillis = 0L,
                disabled = audio.disabled,
                audioEnhance = audio.audioEnhance.sanitized(),
                keyframes = subKf,
                ducking = audio.ducking.sanitized(),
            )
            cursorAt += segDur
            producedDur += segDur
        }
        if (partSlices.isEmpty()) {
            audioSkippedCount++
            continue
        }
        if (producedDur < audio.outMillis - audio.inMillis) {
            audioTrimmedCount++
        }
        if (partSlices.size == 1) {
            val only = partSlices[0]
            val (fadeIn, fadeOut) = sanitizeFadePair(audio.fadeInMillis, audio.fadeOutMillis, only.durationMillis)
            partSlices[0] = only.copy(fadeInMillis = fadeIn, fadeOutMillis = fadeOut)
        } else {
            val first = partSlices[0]
            val last = partSlices[partSlices.lastIndex]
            partSlices[0] = first.copy(fadeInMillis = audio.fadeInMillis.coerceIn(0L, first.durationMillis))
            partSlices[partSlices.lastIndex] = last.copy(fadeOutMillis = audio.fadeOutMillis.coerceIn(0L, last.durationMillis))
        }
        audioSlices += partSlices
    }
    if (audioTrimmedCount > 0) {
        notes += "独立音频超出主轨末尾，已自动裁齐至成片时长"
    }
    if (audioSkippedCount > 0) {
        notes += "有 $audioSkippedCount 段音频位于主轨结束之后，已跳过"
    }

    val pipSlices = ArrayList<ExportPipSlice>(project.pipOverlays.size)
    for ((pipIdx, rawPip) in project.pipOverlays.withIndex()) {
        val pip = sanitizeClipPipOverlay(rawPip) ?: continue
        if (!includeDisabled && pip.disabled) continue
        if (pip.startAtMillis >= at) continue
        val mat = materialOf(pip.source)
        val part = mat.usableParts().firstOrNull()
        if (part == null || mat?.hasVideo == false) {
            notes += "第 ${pipIdx + 1} 个画中画/贴纸不可用，导出时已跳过"
            continue
        }
        val effectiveDur = minOf(pip.durationMillis, at - pip.startAtMillis).coerceAtLeast(0L)
        if (effectiveDur <= 0L) continue
        val ext = part.file.extension.lowercase()
        val isStill = ext in setOf("jpg", "jpeg", "png", "webp", "bmp", "gif")
        estimated += part.estimatedBytesFor(if (isStill) part.endMillis - part.startMillis else effectiveDur)
        pipSlices += ExportPipSlice(
            file = part.file,
            startAtMillis = pip.startAtMillis,
            durationMillis = effectiveDur,
            posX = pip.posX,
            posY = pip.posY,
            scale = pip.scale,
            opacity = pip.opacity,
            isStill = isStill,
            rotationDeg = pip.rotationDeg,
            keyframes = if (pip.keyframes.isEmpty) ClipKeyframes.EMPTY else pip.keyframes.trimRange(0L, effectiveDur),
        )
    }

    val textOverlays = project.textOverlays
        .mapNotNull(::sanitizeClipTextOverlay)
        .filter { (includeDisabled || !it.disabled) && it.startAtMillis < at }

    return ExportPlan.Ready(slices, notes, at, estimated, audioSlices, pipSlices, textOverlays)
}

/** 素材里**能用的**那几段。时长为零的分段在时间轴上不占位置。 */
private fun ClipMaterial?.usableParts(): List<MaterialPart> =
    this?.parts.orEmpty().filter { it.endMillis > it.startMillis }

/** 一次裁剪的产物：切出来的那几片、读取的源时长、占用的输出时长以及大约要读多少字节。 */
private data class Cut(
    val slices: List<ExportSlice>,
    val producedSourceMillis: Long,
    val producedOutputMillis: Long,
    val bytes: Long,
)

/**
 * 把「要 [inMillis] `..` [outMillis]」和素材的几段求交集，摆到那条轨的 [atMillis] 处。
 */
private fun cutMaterial(
    parts: List<MaterialPart>,
    inMillis: Long,
    outMillis: Long,
    atMillis: Long,
    volume: Float,
    muted: Boolean,
    speed: Float,
    reversed: Boolean,
    disabled: Boolean,
    fadeInMillis: Long = 0L,
    fadeOutMillis: Long = 0L,
    audioFadeInMillis: Long = 0L,
    audioFadeOutMillis: Long = 0L,
    transform: ClipTransformSettings = ClipTransformSettings(),
    colorAdjust: ClipColorAdjust = ClipColorAdjust(),
    transitionOut: ClipTransition? = null,
    audioEnhance: ClipAudioEnhance = ClipAudioEnhance(),
    keyframes: ClipKeyframes = ClipKeyframes.EMPTY,
    speedCurve: ClipSpeedCurve? = null,
    resolvedLutFile: File? = null,
): Cut {
    val slices = ArrayList<ExportSlice>(parts.size)
    var at = atMillis
    var producedSource = 0L
    var producedOutput = 0L
    var bytes = 0L
    val totalWantedSrc = (outMillis - inMillis).coerceAtLeast(1L).toDouble()
    val orderedParts = if (reversed) parts.asReversed() else parts
    for (part in orderedParts) {
        // 取「要的区间」和「这一段素材」的交集。区间是**含开头、不含结尾**的，
        // 所以正好落在分段边界上的那一段只算后一个分段里的
        val start = maxOf(inMillis, part.startMillis)
        val end = minOf(outMillis, part.endMillis)
        if (end <= start) continue
        val sliceSourceMillis = end - start
        bytes += part.estimatedBytesFor(sliceSourceMillis)
        val subCurve = speedCurve?.let { curve ->
            val uStart = ((start - inMillis).toDouble() / totalWantedSrc).toFloat().coerceIn(0f, 1f)
            val uEnd = ((end - inMillis).toDouble() / totalWantedSrc).toFloat().coerceIn(0f, 1f)
            if (reversed) {
                curve.sliceForSubRange((1f - uEnd).coerceIn(0f, 1f), (1f - uStart).coerceIn(0f, 1f), reversed = false)
            } else {
                curve.sliceForSubRange(uStart, uEnd, reversed = false)
            }
        }
        val sliceOutDur = subCurve?.outputDurationMillis(sliceSourceMillis) ?: scaledDurationMillis(sliceSourceMillis, speed)
        val subKeyframes = if (keyframes.isEmpty) ClipKeyframes.EMPTY else {
            keyframes.trimRange(producedOutput, sliceOutDur)
        }
        val slice = ExportSlice(
            file = part.file,
            inMillis = part.mediaOffsetMillis + (start - part.startMillis),
            outMillis = part.mediaOffsetMillis + (end - part.startMillis),
            atMillis = at,
            volume = volume,
            muted = muted,
            speed = speed,
            reversed = reversed,
            disabled = disabled,
            transform = transform,
            colorAdjust = colorAdjust,
            audioEnhance = audioEnhance,
            keyframes = subKeyframes,
            speedCurve = subCurve,
            resolvedLutFile = resolvedLutFile,
        )
        slices += slice
        val outDur = slice.durationMillis
        at += outDur
        producedSource += sliceSourceMillis
        producedOutput += outDur
    }
    if (slices.isNotEmpty() && (fadeInMillis > 0L || fadeOutMillis > 0L || audioFadeInMillis > 0L || audioFadeOutMillis > 0L)) {
        if (slices.size == 1) {
            val only = slices[0]
            val (vIn, vOut) = sanitizeFadePair(fadeInMillis, fadeOutMillis, only.durationMillis)
            val (aIn, aOut) = sanitizeFadePair(audioFadeInMillis, audioFadeOutMillis, only.durationMillis)
            slices[0] = only.copy(fadeInMillis = vIn, fadeOutMillis = vOut, audioFadeInMillis = aIn, audioFadeOutMillis = aOut)
        } else {
            val first = slices[0]
            val last = slices[slices.lastIndex]
            slices[0] = first.copy(
                fadeInMillis = fadeInMillis.coerceIn(0L, first.durationMillis),
                audioFadeInMillis = audioFadeInMillis.coerceIn(0L, first.durationMillis),
            )
            slices[slices.lastIndex] = last.copy(
                fadeOutMillis = fadeOutMillis.coerceIn(0L, last.durationMillis),
                audioFadeOutMillis = audioFadeOutMillis.coerceIn(0L, last.durationMillis),
            )
        }
    }
    if (slices.isNotEmpty() && transitionOut != null) {
        val last = slices[slices.lastIndex]
        slices[slices.lastIndex] = last.copy(transitionOut = transitionOut)
    }
    return Cut(slices, producedSource, producedOutput, bytes)
}

/**
 * 这一片素材大约要读进来多少字节。
 *
 * 乘除法先乘后除：先除的话，一份 3GB 的素材按 1% 取会直接变成 0。
 */
private fun MaterialPart.estimatedBytesFor(usedMillis: Long): Long {
    val bytes = file.length()
    if (bytes <= 0L) return 0L
    // 长度未知时算不出比例。直接拿 MAX_VALUE 当分母的话，估出来永远是 0
    if (endMillis == UNKNOWN_MATERIAL_MILLIS) return bytes
    val partMillis = endMillis - startMillis
    if (partMillis <= 0L || usedMillis >= partMillis) return bytes
    return bytes * usedMillis / partMillis
}

/**
 * [MaterialPart.endMillis] 的哨兵：**这份素材有多长还不知道**。
 *
 * 它不是「无穷长」，而是「没人问过」。比较用 `==` 就够：
 * 真实时长不可能是 2.9 亿年。
 */
const val UNKNOWN_MATERIAL_MILLIS = Long.MAX_VALUE
