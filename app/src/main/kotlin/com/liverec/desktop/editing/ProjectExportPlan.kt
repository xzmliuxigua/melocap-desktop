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
) {
    val sourceDurationMillis: Long get() = (outMillis - inMillis).coerceAtLeast(0L)
    val durationMillis: Long
        get() = if (isStill) {
            sourceDurationMillis
        } else {
            scaledDurationMillis(sourceDurationMillis, speed)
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
            slices += ExportSlice(
                file = file,
                inMillis = 0L,
                outMillis = segment.durationMillis,
                atMillis = at,
                isStill = true,
                disabled = segment.disabled,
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
    return ExportPlan.Ready(slices, notes, at, estimated)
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
): Cut {
    val slices = ArrayList<ExportSlice>(parts.size)
    var at = atMillis
    var producedSource = 0L
    var producedOutput = 0L
    var bytes = 0L
    val orderedParts = if (reversed) parts.asReversed() else parts
    for (part in orderedParts) {
        // 取「要的区间」和「这一段素材」的交集。区间是**含开头、不含结尾**的，
        // 所以正好落在分段边界上的那一段只算后一个分段里的
        val start = maxOf(inMillis, part.startMillis)
        val end = minOf(outMillis, part.endMillis)
        if (end <= start) continue
        val sliceSourceMillis = end - start
        bytes += part.estimatedBytesFor(sliceSourceMillis)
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
        )
        slices += slice
        val outDur = slice.durationMillis
        at += outDur
        producedSource += sliceSourceMillis
        producedOutput += outDur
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
