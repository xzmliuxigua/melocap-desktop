package com.liverec.desktop.editing

import org.json.JSONArray
import org.json.JSONObject

/**
 * 剪辑专区的一个项目：**一条主视频轨 + 独立音频/BGM 轨**。
 *
 * ## 它和快捷切片（`QuickClipDialog`）是什么关系
 *
 * 快捷切片是「**同一场**录制里挑一段，在 FLV 层切、不重编码」，产物就落在
 * 那一场的目录里（`clip_001.mp4`）。它是快而省的，但**跨不了场次、加不了图片**。
 *
 * 这里是用户 2026-10-07 要的那个「专门的剪辑专区」：
 *
 * > 做一个专门的剪辑专区 / 可以从外面导入视频 / 视频分段要标出来 /
 * > 视频要可以移动前后 / 标记起点终点的时候要在时间线上有标注，期间的时间线要
 * > 变颜色。每段用数字标识。/ 导出之前可以预览 / 支持从其他录制场次导入片段 /
 * > 支持加入音乐和图片 / 剪辑出来的视频都要出现在一个集中的地方，日期也要标注上。
 *
 * 素材可以来自任何一场录制、任何一次外部导入、任何一张图片，所以**必须重编码**
 * （各场次的分辨率/编码参数都不一样）—— 这条路由 FFmpeg 走，见 `FilmExporter`。
 *
 * ## 多轨与叠层扩展
 *
 * 桌面端在主视频轨基础上提供独立音频/BGM 轨（`audioSegments`）、自由文字/水印轨（`textOverlays`）、
 * 画中画/贴纸轨（`pipOverlays`）与标尺标记（`markers`）；成片总时长以主视频轨为准，
 * 辅助轨超出部分在预览与导出时自动裁齐，且空列表不落盘以兼容历史草稿。
 *
 * ## 坐标系
 *
 * 每个片段记的是「**在那份素材自己的时间轴上**从哪儿到哪儿」。录制场次的坐标系
 * 与 [ClipRange] 一致（整场录制的起点为零），所以两边能互相换算；图片不在这套
 * 坐标系里，它只有时长。
 *
 * ## 为什么这一层碰不到文件
 *
 * 时间线的算术（谁在第几秒、挪一下之后各段去哪儿、落盘长什么样）全在这里，
 * 于是全都能在 JVM 上钉住。`ClipProjectStore` 只管把这坨数据放进文件，
 * 导出器只管把它翻译成 FFmpeg 参数 —— 两边都不再自己算一遍位置。
 */
/**
 * 独立音频 / BGM 轨上的音频片段。
 *
 * 与主视频轨分离，支持多段背景音乐、音效或配音叠加混音；工程时长仍由主视频轨决定，
 * 超出主轨末尾的音频在预览与导出时自动裁齐。
 */
data class ClipAudioSegment(
    val id: String = java.util.UUID.randomUUID().toString(),
    val source: ClipSource,
    val range: ClipRange,
    val startAtMillis: Long = 0L,
    val volume: Float = ClipProject.DEFAULT_VOLUME,
    val muted: Boolean = false,
    val fadeInMillis: Long = 0L,
    val fadeOutMillis: Long = 0L,
    val disabled: Boolean = false,
    /** FCP 风格关联主片段 ID（空表示未显式绑定；开启关联跟随时仍按所在位置跟随）。 */
    val anchorSegmentId: String? = null,
    /** 相对所关联主片段起点的偏移毫秒数。 */
    val anchorOffsetMillis: Long = 0L,
    val audioEnhance: ClipAudioEnhance = ClipAudioEnhance(),
    val keyframes: ClipKeyframes = ClipKeyframes.EMPTY,
    val ducking: ClipAudioDucking = ClipAudioDucking(),
) {
    val inMillis: Long get() = range.startMillis
    val outMillis: Long get() = range.endMillis
    val durationMillis: Long get() = (range.endMillis - range.startMillis).coerceAtLeast(0L)
}

enum class ClipAspectRatio(val id: String, val label: String, val ratioW: Int, val ratioH: Int) {
    AUTO("auto", "自适应", 0, 0),
    LANDSCAPE_16_9("16:9", "16:9", 16, 9),
    PORTRAIT_9_16("9:16", "9:16", 9, 16),
    SQUARE_1_1("1:1", "1:1", 1, 1),
    STANDARD_4_3("4:3", "4:3", 4, 3),
    PORTRAIT_3_4("3:4", "3:4", 3, 4);

    companion object {
        fun fromId(id: String?): ClipAspectRatio =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: AUTO
    }
}

enum class ClipResolutionPreset(val id: String, val label: String, val shortEdge: Int) {
    AUTO("auto", "自适应", 0),
    P720("720p", "720p", 720),
    P1080("1080p", "1080p", 1080),
    P1440("2k", "2K", 1440),
    P2160("4k", "4K", 2160);

    companion object {
        fun fromId(id: String?): ClipResolutionPreset =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: AUTO
    }
}

enum class ClipFpsPreset(val id: String, val label: String, val fps: Int) {
    AUTO("auto", "自适应", 0),
    FPS24("24", "24", 24),
    FPS30("30", "30", 30),
    FPS50("50", "50", 50),
    FPS60("60", "60", 60);

    companion object {
        fun fromId(id: String?): ClipFpsPreset =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: AUTO
    }
}

enum class ClipExportQuality(val id: String, val label: String, val crf: Int) {
    STANDARD("standard", "标准", 23),
    HIGH("high", "高清", 19),
    ULTRA("ultra", "超清", 16);

    companion object {
        fun fromId(id: String?): ClipExportQuality =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: STANDARD
    }
}

enum class ClipBackgroundMode(val id: String, val label: String) {
    BLACK("black", "纯黑"),
    BLUR("blur", "模糊背景");

    companion object {
        fun fromId(id: String?): ClipBackgroundMode =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: BLACK
    }
}

/**
 * 片段画面变换参数（默认无变换；位移为相对画布宽高的归一化比例，旋转为顺时针角度）。
 * 预览与 FFmpeg 导出严格共享同一套坐标系与顺序（镜像/缩放 → 旋转 → 位移 → 不透明度 → 合成背景）。
 */
data class ClipTransformSettings(
    val scale: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val rotationDeg: Float = 0f,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val opacity: Float = 1f,
    val backgroundMode: ClipBackgroundMode = ClipBackgroundMode.BLACK,
) {
    val isDefault: Boolean
        get() = kotlin.math.abs(scale - 1f) < 0.0001f &&
            kotlin.math.abs(offsetX) < 0.0001f &&
            kotlin.math.abs(offsetY) < 0.0001f &&
            kotlin.math.abs(rotationDeg) < 0.01f &&
            !flipH && !flipV &&
            kotlin.math.abs(opacity - 1f) < 0.0001f &&
            backgroundMode == ClipBackgroundMode.BLACK
}

/** 片段调色与 3D LUT / 滤镜参数（均默认无偏移，预览 Skia 与 FFmpeg 导出 1:1 对齐）。 */
data class ClipColorAdjust(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val temperature: Float = 0f,
    val sharpen: Float = 0f,
    val filterPresetId: String? = null,
    val lutRef: String? = null,
    val filterIntensity: Float = 1f,
) {
    val hasLutOrPreset: Boolean
        get() = (!filterPresetId.isNullOrBlank() || !lutRef.isNullOrBlank()) && filterIntensity > 0.001f

    val isDefault: Boolean
        get() = kotlin.math.abs(brightness) < 0.0001f &&
            kotlin.math.abs(contrast) < 0.0001f &&
            kotlin.math.abs(saturation) < 0.0001f &&
            kotlin.math.abs(temperature) < 0.0001f &&
            kotlin.math.abs(sharpen) < 0.0001f &&
            filterPresetId.isNullOrBlank() &&
            lutRef.isNullOrBlank()
}

private fun cleanFiniteFloat(v: Float, min: Float, max: Float, default: Float): Float {
    if (!v.isFinite()) return default
    val clamped = v.coerceIn(min, max)
    return if (kotlin.math.abs(clamped) < 0.00001f) 0f else clamped
}

fun sanitizeClipTransform(t: ClipTransformSettings): ClipTransformSettings {
    val scale = cleanFiniteFloat(t.scale, 0.1f, 4.0f, 1f)
    val ox = cleanFiniteFloat(t.offsetX, -1.0f, 1.0f, 0f)
    val oy = cleanFiniteFloat(t.offsetY, -1.0f, 1.0f, 0f)
    val rot = cleanFiniteFloat(t.rotationDeg, -180f, 180f, 0f)
    val op = cleanFiniteFloat(t.opacity, 0f, 1f, 1f)
    return ClipTransformSettings(
        scale = if (kotlin.math.abs(scale - 1f) < 0.0001f) 1f else scale,
        offsetX = ox,
        offsetY = oy,
        rotationDeg = if (kotlin.math.abs(rot) < 0.01f) 0f else rot,
        flipH = t.flipH,
        flipV = t.flipV,
        opacity = if (kotlin.math.abs(op - 1f) < 0.0001f) 1f else op,
        backgroundMode = t.backgroundMode,
    )
}

fun sanitizeClipColorAdjust(c: ClipColorAdjust): ClipColorAdjust {
    val cleanPreset = c.filterPresetId?.trim()?.takeIf { it.isNotEmpty() && LutPresets.findPreset(it) != null }
    val cleanLutRef = c.lutRef?.trim()?.takeIf { it.isNotEmpty() && !it.contains("..") }
    val effectivePreset = if (cleanLutRef != null) null else cleanPreset
    return ClipColorAdjust(
        brightness = cleanFiniteFloat(c.brightness, -1f, 1f, 0f),
        contrast = cleanFiniteFloat(c.contrast, -1f, 1f, 0f),
        saturation = cleanFiniteFloat(c.saturation, -1f, 1f, 0f),
        temperature = cleanFiniteFloat(c.temperature, -1f, 1f, 0f),
        sharpen = cleanFiniteFloat(c.sharpen, 0f, 1f, 0f),
        filterPresetId = effectivePreset,
        lutRef = cleanLutRef,
        filterIntensity = cleanFiniteFloat(c.filterIntensity, 0f, 1f, 1f),
    )
}

/**
 * 草稿画幅与导出规格设置（对齐剪映「草稿参数」）。
 * 全部字段默认为自适应/标准，兼容既有草稿无需迁移版本。
 */
data class ClipCanvasSettings(
    val aspectRatio: ClipAspectRatio = ClipAspectRatio.AUTO,
    val resolution: ClipResolutionPreset = ClipResolutionPreset.AUTO,
    val fps: ClipFpsPreset = ClipFpsPreset.AUTO,
    val quality: ClipExportQuality = ClipExportQuality.STANDARD,
) {
    val isDefault: Boolean
        get() = aspectRatio == ClipAspectRatio.AUTO &&
            resolution == ClipResolutionPreset.AUTO &&
            fps == ClipFpsPreset.AUTO &&
            quality == ClipExportQuality.STANDARD
}

/** 依据源画布与草稿规格计算偶数对齐的输出宽高与帧率。 */
data class ResolvedCanvasSpec(val width: Int, val height: Int, val fps: Double)

fun resolveCanvasDimensions(
    baseWidth: Int,
    baseHeight: Int,
    baseFps: Double,
    settings: ClipCanvasSettings,
): ResolvedCanvasSpec {
    fun even(v: Int): Int = if (v <= 2) 2 else v - (v % 2)
    val safeW = if (baseWidth > 0) baseWidth else 1280
    val safeH = if (baseHeight > 0) baseHeight else 720
    val targetRatio = if (settings.aspectRatio != ClipAspectRatio.AUTO) {
        settings.aspectRatio.ratioW.toDouble() / settings.aspectRatio.ratioH.toDouble()
    } else {
        safeW.toDouble() / safeH.toDouble()
    }
    val (outW, outH) = when {
        settings.resolution != ClipResolutionPreset.AUTO -> {
            val shortEdge = settings.resolution.shortEdge
            if (targetRatio >= 1.0) {
                even(kotlin.math.round(shortEdge * targetRatio).toInt()) to even(shortEdge)
            } else {
                even(shortEdge) to even(kotlin.math.round(shortEdge / targetRatio).toInt())
            }
        }
        settings.aspectRatio != ClipAspectRatio.AUTO -> {
            val baseShort = minOf(safeW, safeH).coerceAtLeast(2)
            if (targetRatio >= 1.0) {
                even(kotlin.math.round(baseShort * targetRatio).toInt()) to even(baseShort)
            } else {
                even(baseShort) to even(kotlin.math.round(baseShort / targetRatio).toInt())
            }
        }
        else -> even(safeW) to even(safeH)
    }
    val outFps = if (settings.fps != ClipFpsPreset.AUTO) {
        settings.fps.fps.toDouble()
    } else {
        baseFps.takeIf { it in 1.0..120.0 }?.coerceIn(24.0, 60.0) ?: 30.0
    }
    return ResolvedCanvasSpec(outW, outH, outFps)
}

/**
 * 草稿级工作台视图与导出偏好记忆（随 `project.json` 保存，重开草稿不丢标记、锁轨、静音与导出选项）。
 */
data class ClipEditorSessionState(
    val markInMillis: Long? = null,
    val markOutMillis: Long? = null,
    val exportMarkedRangeOnly: Boolean = false,
    val mainTrackMuted: Boolean = false,
    val mainTrackLocked: Boolean = false,
    val subtitleTrackLocked: Boolean = false,
    val showSubtitles: Boolean = true,
    val showDanmaku: Boolean = true,
    val showGiftHighlights: Boolean = false,
    val subtitleMode: String? = null,
    val hardwareAcceleration: String? = null,
    val burnDanmaku: Boolean = false,
    val includeNormalDanmaku: Boolean = true,
    val includeSuperChat: Boolean = true,
    val burnGiftBanners: Boolean = false,
    /** FCP 风格关联片段跟随主轨（默认开启：增删移拆裁主轨时音频/文字/画中画/标记同步跟随）。 */
    val connectedClipsFollow: Boolean = true,
) {
    val isDefault: Boolean get() = this == ClipEditorSessionState()
}

data class ClipProject(
    val name: String,
    val segments: List<ClipSegment> = emptyList(),
    val createdAtMillis: Long = 0L,
    val updatedAtMillis: Long = 0L,
    val audioSegments: List<ClipAudioSegment> = emptyList(),
    val canvasSettings: ClipCanvasSettings = ClipCanvasSettings(),
    val editorState: ClipEditorSessionState = ClipEditorSessionState(),
    val textOverlays: List<ClipTextOverlay> = emptyList(),
    val pipOverlays: List<ClipPipOverlay> = emptyList(),
    val markers: List<ClipMarker> = emptyList(),
    val compoundClips: List<ClipCompoundClip> = emptyList(),
) {
    /** 成片的名义时长 = 各段之和。 */
    val durationMillis: Long get() = segments.sumOf { it.durationMillis }

    /** 还没加任何素材的空项目 —— 导出按钮该是灰的。 */
    val isEmpty: Boolean get() = segments.isEmpty()

    companion object {
        /**
         * 一张图片最短显示多久。1 秒以下肉眼看不出来是一段内容，只像闪了一下。
         */
        const val MIN_STILL_MILLIS = 1_000L

        /**
         * 一张图片最长显示多久（10 分钟）。
         *
         * 上界不是防手滑，是防一个**看不出来**的错误：图片的时长多数来自弹窗里
         * 那个输入框，单位是秒，用户想填 3 打成 3000 就会得到一张 50 分钟的静止画面 ——
         * 而成片导出来要等同样久。夹到 10 分钟他能当场看出不对。
         */
        const val MAX_STILL_MILLIS = 10L * 60L * 1000L

        /** 项目名在盘上的长度上限。名字会长在列表里，也会进文件名。 */
        const val MAX_NAME_LENGTH = 60

        const val MIN_VOLUME = 0f
        const val MAX_VOLUME = 2f
        const val DEFAULT_VOLUME = 1f

        const val MIN_SPEED = 0.25f
        const val MAX_SPEED = 4f
        const val DEFAULT_SPEED = 1f

        const val MAX_FADE_MILLIS = 10_000L
    }
}

fun sanitizeVolume(volume: Float): Float =
    if (volume.isFinite()) volume.coerceIn(ClipProject.MIN_VOLUME, ClipProject.MAX_VOLUME) else ClipProject.DEFAULT_VOLUME

fun sanitizeSpeed(speed: Float): Float =
    if (speed.isFinite()) speed.coerceIn(ClipProject.MIN_SPEED, ClipProject.MAX_SPEED) else ClipProject.DEFAULT_SPEED

/**
 * 归一化淡入与淡出时长：夹取负值与上限，且当淡入 + 淡出超过总时长时按比例缩放，
 * 避免片段裁短后把其中一端静默清零。
 */
fun sanitizeFadePair(fadeInMillis: Long, fadeOutMillis: Long, durationMillis: Long): Pair<Long, Long> {
    val safeDur = durationMillis.coerceAtLeast(0L)
    if (safeDur <= 0L) return 0L to 0L
    val rawIn = fadeInMillis.coerceIn(0L, ClipProject.MAX_FADE_MILLIS)
    val rawOut = fadeOutMillis.coerceIn(0L, ClipProject.MAX_FADE_MILLIS)
    val sum = rawIn + rawOut
    if (sum <= safeDur || sum <= 0L) return rawIn to rawOut
    val scaledIn = ((rawIn.toDouble() / sum.toDouble()) * safeDur.toDouble()).toLong().coerceIn(0L, safeDur)
    val scaledOut = (safeDur - scaledIn).coerceAtLeast(0L)
    return scaledIn to scaledOut
}

internal fun scaledDurationMillis(sourceDurationMillis: Long, speed: Float): Long {
    if (sourceDurationMillis <= 0L) return 0L
    val safeSpeed = sanitizeSpeed(speed)
    if (safeSpeed == 1f) return sourceDurationMillis
    return (sourceDurationMillis.toDouble() / safeSpeed.toDouble()).toLong().coerceAtLeast(1L)
}

internal fun scaledOffsetMillis(sourceOffsetMillis: Long, speed: Float): Long {
    if (sourceOffsetMillis <= 0L) return 0L
    val safeSpeed = sanitizeSpeed(speed)
    if (safeSpeed == 1f) return sourceOffsetMillis
    return (sourceOffsetMillis.toDouble() / safeSpeed.toDouble()).toLong().coerceAtLeast(0L)
}

/** 素材从哪来。决定**能不能读**（场次要能被 `RecordingStorage` 找到）。 */
enum class ClipSourceKind(val key: String) {
    /** 本机的一场录制。`ref` 是相对录制根目录的路径，如 `bilibili_21452505/20260918_214530`。 */
    SESSION("SESSION"),

    /**
     * 从外面导进来的素材。`ref` 是**相对项目目录**的路径，形如 `media/20261007_214012_我拍的.mp4`。
     *
     * 存的不是文件选择器给的那个绝对路径：那份文件可以被用户挪走、删掉，而导出要在
     * 几周后还能读到 —— 所以导入时把内容**拷一份**进项目目录。理由的完整版见 `ExternalMedia`。
     */
    FILE("FILE"),
    ;

    companion object {
        /** 认不出来返回 null —— 落盘的脏数据不该被猜成一个能读的来源。 */
        fun fromKey(key: String?): ClipSourceKind? = when (key) {
            "SESSION", "INTERNAL_RECORDING" -> SESSION
            "FILE", "EXTERNAL_IMPORT" -> FILE
            else -> entries.firstOrNull { it.key == key || it.name == key }
        }
    }
}

/**
 * 一段素材在哪儿。
 *
 * 为什么两条路存的都是**相对路径**，而不是绝对路径：绝对路径里有用户名和盘符，
 * 而项目可以跟着整个目录被拷走。存相对路径，项目在换机器后只要还叫同一个名字就还能对上。
 *
 * 场次相对于录制根目录，导入的素材相对于**项目目录** —— 两个根不一样，
 * 而两边都从 `RecordingStorage.resolveRelative` 还原。
 */
data class ClipSource(val kind: ClipSourceKind, val ref: String) {
    companion object {
        fun session(relativePath: String) = ClipSource(ClipSourceKind.SESSION, relativePath)
        fun file(relativePath: String) = ClipSource(ClipSourceKind.FILE, relativePath)
    }
}

/**
 * 视频轨上的一段。
 *
 * 两个变体合在一个 sealed 里，是为了让「时间线上第 N 段占多长」这个问题只有
 * **一个**答案来源（[durationMillis]）—— 分成两个列表的话，每个算位置的地方
 * 都要自己记得两边的规则。
 */
sealed interface ClipSegment {

    val id: String
    val source: ClipSource
    val range: ClipRange
    val disabled: Boolean

    /** 它在成片里占多长。 */
    val durationMillis: Long

    /** 从某段素材里取 [inMillis] 到 [outMillis]。 */
    data class Video(
        override val id: String = java.util.UUID.randomUUID().toString(),
        override val source: ClipSource,
        override val range: ClipRange,
        val volume: Float = ClipProject.DEFAULT_VOLUME,
        val muted: Boolean = false,
        val speed: Float = ClipProject.DEFAULT_SPEED,
        val reversed: Boolean = false,
        override val disabled: Boolean = false,
        val fadeInMillis: Long = 0L,
        val fadeOutMillis: Long = 0L,
        val audioFadeInMillis: Long = 0L,
        val audioFadeOutMillis: Long = 0L,
        val transform: ClipTransformSettings = ClipTransformSettings(),
        val colorAdjust: ClipColorAdjust = ClipColorAdjust(),
        val transitionOut: ClipTransition? = null,
        val audioEnhance: ClipAudioEnhance = ClipAudioEnhance(),
        val keyframes: ClipKeyframes = ClipKeyframes.EMPTY,
        val speedCurve: ClipSpeedCurve? = null,
    ) : ClipSegment {
        val inMillis: Long get() = range.startMillis
        val outMillis: Long get() = range.endMillis
        val sourceDurationMillis: Long get() = (range.endMillis - range.startMillis).coerceAtLeast(0L)
        override val durationMillis: Long
            get() = speedCurve?.outputDurationMillis(sourceDurationMillis)
                ?: scaledDurationMillis(sourceDurationMillis, speed)

        /** 源偏移转本段输出局部时间（兼容常量倍速与曲线变速）。 */
        fun sourceOffsetToTimelineMillis(sourceOffsetMillis: Long): Long =
            speedCurve?.sourceToTimelineMillis(sourceOffsetMillis, sourceDurationMillis)
                ?: scaledDurationMillis(sourceOffsetMillis.coerceIn(0L, sourceDurationMillis), speed)

        /** 本段输出局部时间转源偏移（兼容常量倍速与曲线变速）。 */
        fun timelineOffsetToSourceMillis(timelineOffsetMillis: Long): Long =
            speedCurve?.timelineToSourceMillis(timelineOffsetMillis, sourceDurationMillis)
                ?: kotlin.math.round(timelineOffsetMillis.coerceAtLeast(0L).toDouble() * sanitizeSpeed(speed).toDouble())
                    .toLong().coerceIn(0L, sourceDurationMillis)

        constructor(source: ClipSource, inMillis: Long, outMillis: Long) : this(
            id = java.util.UUID.randomUUID().toString(),
            source = source,
            range = ClipRange(inMillis, outMillis),
        )

        constructor(source: ClipSource, range: ClipRange) : this(
            id = java.util.UUID.randomUUID().toString(),
            source = source,
            range = range,
        )
    }

    /** 一张静止的图片，显示 [durationMillis]。 */
    data class Still(
        override val id: String = java.util.UUID.randomUUID().toString(),
        override val source: ClipSource,
        override val durationMillis: Long,
        override val disabled: Boolean = false,
        val transform: ClipTransformSettings = ClipTransformSettings(),
        val colorAdjust: ClipColorAdjust = ClipColorAdjust(),
        val transitionOut: ClipTransition? = null,
        val keyframes: ClipKeyframes = ClipKeyframes.EMPTY,
    ) : ClipSegment {
        override val range: ClipRange get() = ClipRange(0L, durationMillis)

        constructor(source: ClipSource, durationMillis: Long) : this(
            id = java.util.UUID.randomUUID().toString(),
            source = source,
            durationMillis = durationMillis,
        )
    }
}

/** 一段要保留的时间区间。基准是**整场录制的起点**，不是「第几段第几毫秒」。 */
data class ClipRange(val startMillis: Long, val endMillis: Long) {
    constructor(startMillis: Number, endMillis: Number) : this(startMillis.toLong(), endMillis.toLong())
}

// ───────────────────── 时间线上的算术 ─────────────────────

/**
 * 第 [index] 段在成片时间轴上的起点 = 它前面各段之和。
 *
 * [index] 夹在 `[0, size]`：问到末尾给总长、问到负数给零。**越界不抛**是有意的 ——
 * 界面上算位置的地方（画布宽度换算、拖动的落点）会拿到各种边界下标。
 */
fun clipOffsetOf(segments: List<ClipSegment>, index: Int): Long {
    val end = index.coerceIn(0, segments.size)
    var sum = 0L
    for (i in 0 until end) sum += segments[i].durationMillis
    return sum
}

/** 追加一段。[segment] 作废（见 [sanitizeClipSegment]）时原样返回。 */
fun appendClipSegment(segments: List<ClipSegment>, segment: ClipSegment): List<ClipSegment> {
    val clean = sanitizeClipSegment(segment) ?: return segments
    return segments + clean
}

/** 删掉第 [index] 段。下标越界原样返回。 */
fun removeClipSegment(segments: List<ClipSegment>, index: Int): List<ClipSegment> =
    removeAt(segments, index)

/**
 * 把第 [from] 段挪到第 [to] 位（其余保持相对顺序）。
 *
 * 「挪到第 to 位」= 先抽出来、再插到那个位置，**不是交换** —— 交换在拖拽里会让人来回试。
 * 任一下标越界就原样返回。
 */
fun moveClipSegment(segments: List<ClipSegment>, from: Int, to: Int): List<ClipSegment> =
    moveTo(segments, from, to)

internal fun <T> removeAt(list: List<T>, index: Int): List<T> {
    if (index !in list.indices) return list
    return list.filterIndexed { i, _ -> i != index }
}

internal fun <T> moveTo(list: List<T>, from: Int, to: Int): List<T> {
    if (from !in list.indices || to !in list.indices) return list
    if (from == to) return list
    val out = list.toMutableList()
    val moved = out.removeAt(from)
    out.add(to, moved)
    return out
}

// ───────────────────── 归一化 ─────────────────────

/**
 * 把一段素材夹成能用的形状；作废的返回 `null`。
 *
 * 规则：
 * - 来源的指向是空白 ⟹ 作废
 * - 入点负数夹到 0
 * - 出点不大于入点 ⟹ 作废（零长或倒着的片段没有任何合法解释）
 * - 图片时长夹进 [ClipProject.MIN_STILL_MILLIS] `..` [ClipProject.MAX_STILL_MILLIS]
 *
 * **不校验出点是否超过素材真实长度**：那要打开素材才知道，而这一层不碰文件。
 */
fun sanitizeClipSegment(segment: ClipSegment): ClipSegment? {
    val source = sanitizeClipSource(segment.source) ?: return null
    // 磁盘上可能躺着早期版本写下的空 id（次构造函数曾经硬编码 ""）。
    // 补一个唯一的，否则时间线里 remember(segment.id) / pointerInput(segment.id) 会全部同键
    val id = segment.id.ifBlank { java.util.UUID.randomUUID().toString() }
    return when (segment) {
        is ClipSegment.Video -> {
            val start = segment.inMillis.coerceAtLeast(0L)
            if (segment.outMillis <= start) {
                null
            } else {
                val safeSpeed = sanitizeSpeed(segment.speed)
                val safeCurve = segment.speedCurve?.sanitized()?.takeUnless {
                    it.preset == SpeedCurvePreset.NONE && it.isFlat
                }
                val srcDur = segment.outMillis - start
                val outDuration = safeCurve?.outputDurationMillis(srcDur) ?: scaledDurationMillis(srcDur, safeSpeed)
                val (vFadeIn, vFadeOut) = sanitizeFadePair(segment.fadeInMillis, segment.fadeOutMillis, outDuration)
                val (aFadeIn, aFadeOut) = sanitizeFadePair(segment.audioFadeInMillis, segment.audioFadeOutMillis, outDuration)
                ClipSegment.Video(
                    id = id,
                    source = source,
                    range = ClipRange(start, segment.outMillis),
                    volume = sanitizeVolume(segment.volume),
                    muted = segment.muted,
                    speed = safeSpeed,
                    reversed = segment.reversed,
                    disabled = segment.disabled,
                    fadeInMillis = vFadeIn,
                    fadeOutMillis = vFadeOut,
                    audioFadeInMillis = aFadeIn,
                    audioFadeOutMillis = aFadeOut,
                    transform = sanitizeClipTransform(segment.transform),
                    colorAdjust = sanitizeClipColorAdjust(segment.colorAdjust),
                    transitionOut = sanitizeClipTransition(segment.transitionOut),
                    audioEnhance = segment.audioEnhance.sanitized(),
                    keyframes = segment.keyframes.sanitized(outDuration),
                    speedCurve = safeCurve,
                )
            }
        }
        is ClipSegment.Still -> {
            if (source.kind != ClipSourceKind.FILE) return null
            val safeDur = segment.durationMillis.coerceIn(
                ClipProject.MIN_STILL_MILLIS,
                ClipProject.MAX_STILL_MILLIS,
            )
            ClipSegment.Still(
                id = id,
                source = source,
                durationMillis = safeDur,
                disabled = segment.disabled,
                transform = sanitizeClipTransform(segment.transform),
                colorAdjust = sanitizeClipColorAdjust(segment.colorAdjust),
                transitionOut = sanitizeClipTransition(segment.transitionOut),
                keyframes = segment.keyframes.sanitized(safeDur),
            )
        }
    }
}

fun sanitizeClipAudioSegment(segment: ClipAudioSegment): ClipAudioSegment? {
    val source = sanitizeClipSource(segment.source) ?: return null
    val start = segment.inMillis.coerceAtLeast(0L)
    if (segment.outMillis <= start) return null
    val id = segment.id.ifBlank { java.util.UUID.randomUUID().toString() }
    val dur = segment.outMillis - start
    val (fadeIn, fadeOut) = sanitizeFadePair(segment.fadeInMillis, segment.fadeOutMillis, dur)
    return ClipAudioSegment(
        id = id,
        source = source,
        range = ClipRange(start, segment.outMillis),
        startAtMillis = segment.startAtMillis.coerceAtLeast(0L),
        volume = sanitizeVolume(segment.volume),
        muted = segment.muted,
        fadeInMillis = fadeIn,
        fadeOutMillis = fadeOut,
        disabled = segment.disabled,
        anchorSegmentId = segment.anchorSegmentId?.trim()?.takeIf { it.isNotEmpty() },
        anchorOffsetMillis = if (segment.anchorSegmentId.isNullOrBlank()) 0L else segment.anchorOffsetMillis.coerceAtLeast(0L),
        audioEnhance = segment.audioEnhance.sanitized(),
        keyframes = segment.keyframes.sanitized(dur),
        ducking = segment.ducking.sanitized(),
    )
}

private fun sanitizeClipSource(source: ClipSource): ClipSource? {
    val ref = source.ref.trim()
    if (ref.isEmpty()) return null
    return ClipSource(source.kind, ref)
}

// ───────────────────── 编解码 ─────────────────────

private const val FORMAT_VERSION = 1
private const val KEY_VERSION = "version"
private const val KEY_NAME = "name"
private const val KEY_SEGMENTS = "segments"
private const val KEY_CREATED_AT = "createdAtMillis"
private const val KEY_UPDATED_AT = "updatedAtMillis"
private const val KEY_TYPE = "type"
private const val KEY_SOURCE = "source"
private const val KEY_KIND = "kind"
private const val KEY_REF = "ref"
private const val KEY_IN = "inMillis"
private const val KEY_OUT = "outMillis"
private const val KEY_DURATION = "durationMillis"
private const val KEY_ID = "id"
private const val KEY_VOLUME = "volume"
private const val KEY_MUTED = "muted"
private const val KEY_SPEED = "speed"
private const val KEY_REVERSED = "reversed"
private const val KEY_DISABLED = "disabled"
private const val KEY_FADE_IN = "fadeInMillis"
private const val KEY_FADE_OUT = "fadeOutMillis"
private const val KEY_AUDIO_FADE_IN = "audioFadeInMillis"
private const val KEY_AUDIO_FADE_OUT = "audioFadeOutMillis"
private const val KEY_AUDIO_SEGMENTS = "audioSegments"
private const val KEY_TEXT_OVERLAYS = "textOverlays"
private const val KEY_PIP_OVERLAYS = "pipOverlays"
private const val KEY_MARKERS = "markers"
private const val KEY_START_AT = "startAtMillis"
private const val KEY_ANCHOR_SEGMENT_ID = "anchorSegmentId"
private const val KEY_ANCHOR_OFFSET_MS = "anchorOffsetMillis"
private const val KEY_CANVAS_SETTINGS = "canvasSettings"
private const val KEY_EDITOR_STATE = "editorState"
private const val KEY_TRANSFORM = "transform"
private const val KEY_COLOR_ADJUST = "colorAdjust"
private const val KEY_TRANSITION_OUT = "transitionOut"
private const val KEY_AUDIO_ENHANCE = "audioEnhance"
private const val KEY_KEYFRAMES = "keyframes"
private const val KEY_SPEED_CURVE = "speedCurve"
private const val KEY_DUCKING = "ducking"
private const val KEY_COMPOUND_CLIPS = "compoundClips"
private const val TYPE_VIDEO = "video"
private const val TYPE_STILL = "still"

private fun encodeTransition(raw: ClipTransition?): JSONObject? {
    val clean = sanitizeClipTransition(raw) ?: return null
    return JSONObject()
        .put("type", clean.type.id)
        .put("durationMillis", clean.durationMillis)
}

private fun decodeTransition(obj: JSONObject?): ClipTransition? {
    if (obj == null) return null
    val type = ClipTransitionType.fromId(obj.optString("type", null))
    if (type == ClipTransitionType.NONE) return null
    val dur = obj.optLong("durationMillis", DEFAULT_TRANSITION_MILLIS)
    return sanitizeClipTransition(ClipTransition(type, dur))
}

private fun encodeTransform(raw: ClipTransformSettings): JSONObject? {
    val t = sanitizeClipTransform(raw)
    if (t.isDefault) return null
    val obj = JSONObject()
    if (kotlin.math.abs(t.scale - 1f) >= 0.0001f) obj.put("scale", t.scale.toDouble())
    if (kotlin.math.abs(t.offsetX) >= 0.0001f) obj.put("offsetX", t.offsetX.toDouble())
    if (kotlin.math.abs(t.offsetY) >= 0.0001f) obj.put("offsetY", t.offsetY.toDouble())
    if (kotlin.math.abs(t.rotationDeg) >= 0.01f) obj.put("rotationDeg", t.rotationDeg.toDouble())
    if (t.flipH) obj.put("flipH", true)
    if (t.flipV) obj.put("flipV", true)
    if (kotlin.math.abs(t.opacity - 1f) >= 0.0001f) obj.put("opacity", t.opacity.toDouble())
    if (t.backgroundMode != ClipBackgroundMode.BLACK) obj.put("backgroundMode", t.backgroundMode.id)
    return obj
}

private fun decodeTransform(obj: JSONObject?): ClipTransformSettings {
    if (obj == null) return ClipTransformSettings()
    return sanitizeClipTransform(
        ClipTransformSettings(
            scale = if (obj.has("scale")) obj.optDouble("scale", 1.0).toFloat() else 1f,
            offsetX = if (obj.has("offsetX")) obj.optDouble("offsetX", 0.0).toFloat() else 0f,
            offsetY = if (obj.has("offsetY")) obj.optDouble("offsetY", 0.0).toFloat() else 0f,
            rotationDeg = if (obj.has("rotationDeg")) obj.optDouble("rotationDeg", 0.0).toFloat() else 0f,
            flipH = obj.optBoolean("flipH", false),
            flipV = obj.optBoolean("flipV", false),
            opacity = if (obj.has("opacity")) obj.optDouble("opacity", 1.0).toFloat() else 1f,
            backgroundMode = ClipBackgroundMode.fromId(obj.optString("backgroundMode", null)),
        ),
    )
}

private fun encodeColorAdjust(raw: ClipColorAdjust): JSONObject? {
    val c = sanitizeClipColorAdjust(raw)
    if (c.isDefault) return null
    val obj = JSONObject()
    if (kotlin.math.abs(c.brightness) >= 0.0001f) obj.put("brightness", c.brightness.toDouble())
    if (kotlin.math.abs(c.contrast) >= 0.0001f) obj.put("contrast", c.contrast.toDouble())
    if (kotlin.math.abs(c.saturation) >= 0.0001f) obj.put("saturation", c.saturation.toDouble())
    if (kotlin.math.abs(c.temperature) >= 0.0001f) obj.put("temperature", c.temperature.toDouble())
    if (kotlin.math.abs(c.sharpen) >= 0.0001f) obj.put("sharpen", c.sharpen.toDouble())
    c.filterPresetId?.let { obj.put("filterPresetId", it) }
    c.lutRef?.let { obj.put("lutRef", it) }
    if (!c.filterPresetId.isNullOrBlank() || !c.lutRef.isNullOrBlank()) {
        if (kotlin.math.abs(c.filterIntensity - 1f) >= 0.0001f) {
            obj.put("filterIntensity", c.filterIntensity.toDouble())
        }
    }
    return obj
}

private fun decodeColorAdjust(obj: JSONObject?): ClipColorAdjust {
    if (obj == null) return ClipColorAdjust()
    return sanitizeClipColorAdjust(
        ClipColorAdjust(
            brightness = if (obj.has("brightness")) obj.optDouble("brightness", 0.0).toFloat() else 0f,
            contrast = if (obj.has("contrast")) obj.optDouble("contrast", 0.0).toFloat() else 0f,
            saturation = if (obj.has("saturation")) obj.optDouble("saturation", 0.0).toFloat() else 0f,
            temperature = if (obj.has("temperature")) obj.optDouble("temperature", 0.0).toFloat() else 0f,
            sharpen = if (obj.has("sharpen")) obj.optDouble("sharpen", 0.0).toFloat() else 0f,
            filterPresetId = obj.optString("filterPresetId", "").takeIf { it.isNotBlank() },
            lutRef = obj.optString("lutRef", "").takeIf { it.isNotBlank() },
            filterIntensity = if (obj.has("filterIntensity")) obj.optDouble("filterIntensity", 1.0).toFloat() else 1f,
        ),
    )
}

fun encodeClipProject(project: ClipProject): String {
    val segments = JSONArray()
    for (s in project.segments) {
        val obj = JSONObject().put(KEY_SOURCE, encodeSource(s.source))
        if (s.id.isNotEmpty()) {
            obj.put(KEY_ID, s.id)
        }
        when (s) {
            is ClipSegment.Video -> {
                obj
                    .put(KEY_TYPE, TYPE_VIDEO)
                    .put(KEY_IN, s.inMillis)
                    .put(KEY_OUT, s.outMillis)
                val cleanVolume = sanitizeVolume(s.volume)
                if (kotlin.math.abs(cleanVolume - ClipProject.DEFAULT_VOLUME) > 0.0001f) {
                    obj.put(KEY_VOLUME, cleanVolume.toDouble())
                }
                if (s.muted) {
                    obj.put(KEY_MUTED, true)
                }
                val cleanSpeed = sanitizeSpeed(s.speed)
                if (kotlin.math.abs(cleanSpeed - ClipProject.DEFAULT_SPEED) > 0.0001f) {
                    obj.put(KEY_SPEED, cleanSpeed.toDouble())
                }
                if (s.reversed) {
                    obj.put(KEY_REVERSED, true)
                }
                if (s.disabled) {
                    obj.put(KEY_DISABLED, true)
                }
                val (vFadeIn, vFadeOut) = sanitizeFadePair(s.fadeInMillis, s.fadeOutMillis, s.durationMillis)
                if (vFadeIn > 0L) obj.put(KEY_FADE_IN, vFadeIn)
                if (vFadeOut > 0L) obj.put(KEY_FADE_OUT, vFadeOut)
                val (aFadeIn, aFadeOut) = sanitizeFadePair(s.audioFadeInMillis, s.audioFadeOutMillis, s.durationMillis)
                if (aFadeIn > 0L) obj.put(KEY_AUDIO_FADE_IN, aFadeIn)
                if (aFadeOut > 0L) obj.put(KEY_AUDIO_FADE_OUT, aFadeOut)
                encodeTransform(s.transform)?.let { obj.put(KEY_TRANSFORM, it) }
                encodeColorAdjust(s.colorAdjust)?.let { obj.put(KEY_COLOR_ADJUST, it) }
                encodeTransition(s.transitionOut)?.let { obj.put(KEY_TRANSITION_OUT, it) }
                encodeAudioEnhance(s.audioEnhance)?.let { obj.put(KEY_AUDIO_ENHANCE, it) }
                encodeKeyframes(s.keyframes)?.let { obj.put(KEY_KEYFRAMES, it) }
                encodeSpeedCurve(s.speedCurve)?.let { obj.put(KEY_SPEED_CURVE, it) }
            }
            is ClipSegment.Still -> {
                obj
                    .put(KEY_TYPE, TYPE_STILL)
                    .put(KEY_DURATION, s.durationMillis)
                if (s.disabled) {
                    obj.put(KEY_DISABLED, true)
                }
                encodeTransform(s.transform)?.let { obj.put(KEY_TRANSFORM, it) }
                encodeColorAdjust(s.colorAdjust)?.let { obj.put(KEY_COLOR_ADJUST, it) }
                encodeTransition(s.transitionOut)?.let { obj.put(KEY_TRANSITION_OUT, it) }
                encodeKeyframes(s.keyframes)?.let { obj.put(KEY_KEYFRAMES, it) }
            }
        }
        segments.put(obj)
    }
    val json = JSONObject()
        .put(KEY_VERSION, FORMAT_VERSION)
        .put(KEY_NAME, cleanProjectName(project.name))
        .put(KEY_SEGMENTS, segments)
    if (project.createdAtMillis > 0L) {
        json.put(KEY_CREATED_AT, project.createdAtMillis)
    }
    if (project.updatedAtMillis > 0L) {
        json.put(KEY_UPDATED_AT, project.updatedAtMillis)
    }
    if (project.audioSegments.isNotEmpty()) {
        val audioArray = JSONArray()
        for (a in project.audioSegments) {
            val clean = sanitizeClipAudioSegment(a) ?: continue
            val obj = JSONObject()
                .put(KEY_ID, clean.id)
                .put(KEY_SOURCE, encodeSource(clean.source))
                .put(KEY_IN, clean.inMillis)
                .put(KEY_OUT, clean.outMillis)
            if (clean.startAtMillis > 0L) obj.put(KEY_START_AT, clean.startAtMillis)
            if (kotlin.math.abs(clean.volume - ClipProject.DEFAULT_VOLUME) > 0.0001f) {
                obj.put(KEY_VOLUME, clean.volume.toDouble())
            }
            if (clean.muted) obj.put(KEY_MUTED, true)
            if (clean.fadeInMillis > 0L) obj.put(KEY_FADE_IN, clean.fadeInMillis)
            if (clean.fadeOutMillis > 0L) obj.put(KEY_FADE_OUT, clean.fadeOutMillis)
            if (clean.disabled) obj.put(KEY_DISABLED, true)
            clean.anchorSegmentId?.let {
                obj.put(KEY_ANCHOR_SEGMENT_ID, it)
                if (clean.anchorOffsetMillis > 0L) obj.put(KEY_ANCHOR_OFFSET_MS, clean.anchorOffsetMillis)
            }
            encodeAudioEnhance(clean.audioEnhance)?.let { obj.put(KEY_AUDIO_ENHANCE, it) }
            encodeKeyframes(clean.keyframes)?.let { obj.put(KEY_KEYFRAMES, it) }
            encodeAudioDucking(clean.ducking)?.let { obj.put(KEY_DUCKING, it) }
            audioArray.put(obj)
        }
        if (audioArray.length() > 0) {
            json.put(KEY_AUDIO_SEGMENTS, audioArray)
        }
    }
    if (!project.canvasSettings.isDefault) {
        val cs = project.canvasSettings
        json.put(
            KEY_CANVAS_SETTINGS,
            JSONObject()
                .put("aspectRatio", cs.aspectRatio.id)
                .put("resolution", cs.resolution.id)
                .put("fps", cs.fps.id)
                .put("quality", cs.quality.id),
        )
    }
    if (!project.editorState.isDefault) {
        val st = project.editorState
        val stObj = JSONObject()
            .put("exportMarkedRangeOnly", st.exportMarkedRangeOnly)
            .put("mainTrackMuted", st.mainTrackMuted)
            .put("mainTrackLocked", st.mainTrackLocked)
            .put("subtitleTrackLocked", st.subtitleTrackLocked)
            .put("showSubtitles", st.showSubtitles)
            .put("showDanmaku", st.showDanmaku)
            .put("showGiftHighlights", st.showGiftHighlights)
            .put("burnDanmaku", st.burnDanmaku)
            .put("includeNormalDanmaku", st.includeNormalDanmaku)
            .put("includeSuperChat", st.includeSuperChat)
            .put("burnGiftBanners", st.burnGiftBanners)
        if (!st.connectedClipsFollow) stObj.put("connectedClipsFollow", false)
        st.markInMillis?.let { stObj.put("markInMillis", it.coerceAtLeast(0L)) }
        st.markOutMillis?.let { stObj.put("markOutMillis", it.coerceAtLeast(0L)) }
        st.subtitleMode?.takeIf { it.isNotBlank() }?.let { stObj.put("subtitleMode", it) }
        st.hardwareAcceleration?.takeIf { it.isNotBlank() }?.let { stObj.put("hardwareAcceleration", it) }
        json.put(KEY_EDITOR_STATE, stObj)
    }
    if (project.textOverlays.isNotEmpty()) {
        val arr = JSONArray()
        for (raw in project.textOverlays) {
            val t = sanitizeClipTextOverlay(raw) ?: continue
            arr.put(
                JSONObject()
                    .put(KEY_ID, t.id)
                    .put("text", t.text)
                    .put(KEY_START_AT, t.startAtMillis)
                    .put(KEY_DURATION, t.durationMillis)
                    .put("posX", t.posX.toDouble())
                    .put("posY", t.posY.toDouble())
                    .put("fontSize", t.fontSize)
                    .put("colorHex", t.colorHex)
                    .put("bgAlpha", t.bgAlpha.toDouble())
                    .apply {
                        if (t.disabled) put(KEY_DISABLED, true)
                        if (t.presetId != FancyTextPreset.CLASSIC.id) put("presetId", t.presetId)
                        if (kotlin.math.abs(t.scale - 1f) >= 0.0001f) put("scale", t.scale.toDouble())
                        if (kotlin.math.abs(t.rotationDeg) >= 0.01f) put("rotationDeg", t.rotationDeg.toDouble())
                        if (kotlin.math.abs(t.opacity - 1f) >= 0.0001f) put("opacity", t.opacity.toDouble())
                        encodeKeyframes(t.keyframes)?.let { put(KEY_KEYFRAMES, it) }
                        t.anchorSegmentId?.let {
                            put(KEY_ANCHOR_SEGMENT_ID, it)
                            if (t.anchorOffsetMillis > 0L) put(KEY_ANCHOR_OFFSET_MS, t.anchorOffsetMillis)
                        }
                    },
            )
        }
        if (arr.length() > 0) json.put(KEY_TEXT_OVERLAYS, arr)
    }
    if (project.pipOverlays.isNotEmpty()) {
        val arr = JSONArray()
        for (raw in project.pipOverlays) {
            val p = sanitizeClipPipOverlay(raw) ?: continue
            arr.put(
                JSONObject()
                    .put(KEY_ID, p.id)
                    .put(KEY_SOURCE, encodeSource(p.source))
                    .put(KEY_START_AT, p.startAtMillis)
                    .put(KEY_DURATION, p.durationMillis)
                    .put("posX", p.posX.toDouble())
                    .put("posY", p.posY.toDouble())
                    .put("scale", p.scale.toDouble())
                    .put("opacity", p.opacity.toDouble())
                    .apply {
                        if (p.disabled) put(KEY_DISABLED, true)
                        if (kotlin.math.abs(p.rotationDeg) >= 0.01f) put("rotationDeg", p.rotationDeg.toDouble())
                        encodeKeyframes(p.keyframes)?.let { put(KEY_KEYFRAMES, it) }
                        p.anchorSegmentId?.let {
                            put(KEY_ANCHOR_SEGMENT_ID, it)
                            if (p.anchorOffsetMillis > 0L) put(KEY_ANCHOR_OFFSET_MS, p.anchorOffsetMillis)
                        }
                    },
            )
        }
        if (arr.length() > 0) json.put(KEY_PIP_OVERLAYS, arr)
    }
    if (project.markers.isNotEmpty()) {
        val arr = JSONArray()
        for (raw in project.markers) {
            val m = sanitizeClipMarker(raw)
            arr.put(
                JSONObject()
                    .put(KEY_ID, m.id)
                    .put("atMillis", m.atMillis)
                    .apply {
                        if (m.label.isNotEmpty()) put("label", m.label)
                        m.anchorSegmentId?.let {
                            put(KEY_ANCHOR_SEGMENT_ID, it)
                            if (m.anchorOffsetMillis > 0L) put(KEY_ANCHOR_OFFSET_MS, m.anchorOffsetMillis)
                        }
                    },
            )
        }
        if (arr.length() > 0) json.put(KEY_MARKERS, arr)
    }
    val cleanCompounds = CompoundClipsLogic.sanitize(project.compoundClips, project.segments)
    if (cleanCompounds.isNotEmpty()) {
        val arr = encodeCompoundClips(cleanCompounds)
        if (arr.length() > 0) json.put(KEY_COMPOUND_CLIPS, arr)
    }
    return json.toString()
}

/**
 * 读不懂就返回 `null`，**绝不猜**。
 *
 * 判据：不是 JSON、版本号比现在新 —— 一律 null。
 * 历史旧版本缺少 version 字段时默认以 1 处理；若包含已废弃的 `audios`
 * 字段则安全忽略，不影响工程加载。
 */
fun decodeClipProject(text: String?): ClipProject? {
    if (text.isNullOrBlank()) return null
    val json = runCatching { JSONObject(text) }.getOrNull() ?: return null
    val version = json.optInt(KEY_VERSION, 1)
    // 只拦「未来的版本」。反过来的方向必须放行：以后往项目里加字段时，
    // 老草稿（版本号小）还要读得出来 —— 不然升级一次就把用户攒的剪辑全作废了
    if (version < 1 || version > FORMAT_VERSION) return null

    val segments = ArrayList<ClipSegment>()
    json.optJSONArray(KEY_SEGMENTS)?.let { array ->
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            decodeSegment(obj)?.let { segments += it }
        }
    }

    val audioSegments = ArrayList<ClipAudioSegment>()
    json.optJSONArray(KEY_AUDIO_SEGMENTS)?.let { array ->
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            decodeAudioSegment(obj)?.let { audioSegments += it }
        }
    }

    val canvasSettings = json.optJSONObject(KEY_CANVAS_SETTINGS)?.let { cs ->
        ClipCanvasSettings(
            aspectRatio = ClipAspectRatio.fromId(cs.optString("aspectRatio", null)),
            resolution = ClipResolutionPreset.fromId(cs.optString("resolution", null)),
            fps = ClipFpsPreset.fromId(cs.optString("fps", null)),
            quality = ClipExportQuality.fromId(cs.optString("quality", null)),
        )
    } ?: ClipCanvasSettings()

    val editorState = json.optJSONObject(KEY_EDITOR_STATE)?.let { st ->
        val rawIn = if (st.has("markInMillis")) st.optLong("markInMillis", -1L).takeIf { it >= 0L } else null
        val rawOut = if (st.has("markOutMillis")) st.optLong("markOutMillis", -1L).takeIf { it >= 0L } else null
        ClipEditorSessionState(
            markInMillis = rawIn,
            markOutMillis = rawOut,
            exportMarkedRangeOnly = st.optBoolean("exportMarkedRangeOnly", false),
            mainTrackMuted = st.optBoolean("mainTrackMuted", false),
            mainTrackLocked = st.optBoolean("mainTrackLocked", false),
            subtitleTrackLocked = st.optBoolean("subtitleTrackLocked", false),
            showSubtitles = st.optBoolean("showSubtitles", true),
            showDanmaku = st.optBoolean("showDanmaku", true),
            showGiftHighlights = st.optBoolean("showGiftHighlights", false),
            subtitleMode = st.optString("subtitleMode", "").takeIf { it.isNotBlank() },
            hardwareAcceleration = st.optString("hardwareAcceleration", "").takeIf { it.isNotBlank() },
            burnDanmaku = st.optBoolean("burnDanmaku", false),
            includeNormalDanmaku = st.optBoolean("includeNormalDanmaku", true),
            includeSuperChat = st.optBoolean("includeSuperChat", true),
            burnGiftBanners = st.optBoolean("burnGiftBanners", false),
            connectedClipsFollow = st.optBoolean("connectedClipsFollow", true),
        )
    } ?: ClipEditorSessionState()

    val textOverlays = ArrayList<ClipTextOverlay>()
    json.optJSONArray(KEY_TEXT_OVERLAYS)?.let { array ->
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val raw = ClipTextOverlay(
                id = obj.optString(KEY_ID, ""),
                text = obj.optString("text", ""),
                startAtMillis = obj.optLong(KEY_START_AT, 0L),
                durationMillis = obj.optLong(KEY_DURATION, DEFAULT_TEXT_OVERLAY_MILLIS),
                posX = obj.optDouble("posX", 0.5).toFloat(),
                posY = obj.optDouble("posY", 0.16).toFloat(),
                fontSize = obj.optInt("fontSize", 42),
                colorHex = obj.optString("colorHex", "#FFFFFF"),
                bgAlpha = obj.optDouble("bgAlpha", 0.35).toFloat(),
                disabled = obj.optBoolean(KEY_DISABLED, false),
                anchorSegmentId = obj.optString(KEY_ANCHOR_SEGMENT_ID, "").takeIf { it.isNotBlank() },
                anchorOffsetMillis = obj.optLong(KEY_ANCHOR_OFFSET_MS, 0L),
                presetId = obj.optString("presetId", FancyTextPreset.CLASSIC.id),
                scale = if (obj.has("scale")) obj.optDouble("scale", 1.0).toFloat() else 1f,
                rotationDeg = if (obj.has("rotationDeg")) obj.optDouble("rotationDeg", 0.0).toFloat() else 0f,
                opacity = if (obj.has("opacity")) obj.optDouble("opacity", 1.0).toFloat() else 1f,
                keyframes = decodeKeyframes(obj.optJSONObject(KEY_KEYFRAMES)),
            )
            sanitizeClipTextOverlay(raw)?.let { textOverlays += it }
        }
    }

    val pipOverlays = ArrayList<ClipPipOverlay>()
    json.optJSONArray(KEY_PIP_OVERLAYS)?.let { array ->
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val src = decodeSource(obj.optJSONObject(KEY_SOURCE)) ?: continue
            val raw = ClipPipOverlay(
                id = obj.optString(KEY_ID, ""),
                source = src,
                startAtMillis = obj.optLong(KEY_START_AT, 0L),
                durationMillis = obj.optLong(KEY_DURATION, DEFAULT_PIP_OVERLAY_MILLIS),
                posX = obj.optDouble("posX", 0.82).toFloat(),
                posY = obj.optDouble("posY", 0.2).toFloat(),
                scale = obj.optDouble("scale", 0.28).toFloat(),
                opacity = obj.optDouble("opacity", 1.0).toFloat(),
                disabled = obj.optBoolean(KEY_DISABLED, false),
                anchorSegmentId = obj.optString(KEY_ANCHOR_SEGMENT_ID, "").takeIf { it.isNotBlank() },
                anchorOffsetMillis = obj.optLong(KEY_ANCHOR_OFFSET_MS, 0L),
                rotationDeg = if (obj.has("rotationDeg")) obj.optDouble("rotationDeg", 0.0).toFloat() else 0f,
                keyframes = decodeKeyframes(obj.optJSONObject(KEY_KEYFRAMES)),
            )
            sanitizeClipPipOverlay(raw)?.let { pipOverlays += it }
        }
    }

    val markers = ArrayList<ClipMarker>()
    json.optJSONArray(KEY_MARKERS)?.let { array ->
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            markers += sanitizeClipMarker(
                ClipMarker(
                    id = obj.optString(KEY_ID, ""),
                    atMillis = obj.optLong("atMillis", 0L),
                    label = obj.optString("label", ""),
                    anchorSegmentId = obj.optString(KEY_ANCHOR_SEGMENT_ID, "").takeIf { it.isNotBlank() },
                    anchorOffsetMillis = obj.optLong(KEY_ANCHOR_OFFSET_MS, 0L),
                ),
            )
        }
    }

    val compoundClips = CompoundClipsLogic.sanitize(
        decodeCompoundClips(json.optJSONArray(KEY_COMPOUND_CLIPS)),
        segments,
    )

    val createdAt = json.optLong(KEY_CREATED_AT, 0L)
    val updatedAt = json.optLong(KEY_UPDATED_AT, createdAt)

    return ClipProject(
        name = json.optString(KEY_NAME, ""),
        segments = segments,
        createdAtMillis = createdAt,
        updatedAtMillis = updatedAt,
        audioSegments = audioSegments,
        canvasSettings = canvasSettings,
        editorState = editorState,
        textOverlays = textOverlays,
        pipOverlays = pipOverlays,
        markers = markers.sortedBy { it.atMillis },
        compoundClips = compoundClips,
    )
}

private fun decodeSegment(obj: JSONObject): ClipSegment? {
    val source = decodeSource(obj.optJSONObject(KEY_SOURCE)) ?: return null
    // 缺 id 或空 id 都补一个：旧草稿里 id 可能是空串（次构造函数曾经写死 ""）
    val id = obj.optString(KEY_ID, "").ifBlank { java.util.UUID.randomUUID().toString() }
    val segment = when (obj.optString(KEY_TYPE)) {
        TYPE_VIDEO -> ClipSegment.Video(
            id = id,
            source = source,
            range = ClipRange(obj.optLong(KEY_IN, -1L), obj.optLong(KEY_OUT, -1L)),
            volume = if (obj.has(KEY_VOLUME)) obj.optDouble(KEY_VOLUME, ClipProject.DEFAULT_VOLUME.toDouble()).toFloat() else ClipProject.DEFAULT_VOLUME,
            muted = obj.optBoolean(KEY_MUTED, false),
            speed = if (obj.has(KEY_SPEED)) obj.optDouble(KEY_SPEED, ClipProject.DEFAULT_SPEED.toDouble()).toFloat() else ClipProject.DEFAULT_SPEED,
            reversed = obj.optBoolean(KEY_REVERSED, false),
            disabled = obj.optBoolean(KEY_DISABLED, false),
            fadeInMillis = obj.optLong(KEY_FADE_IN, 0L),
            fadeOutMillis = obj.optLong(KEY_FADE_OUT, 0L),
            audioFadeInMillis = obj.optLong(KEY_AUDIO_FADE_IN, 0L),
            audioFadeOutMillis = obj.optLong(KEY_AUDIO_FADE_OUT, 0L),
            transform = decodeTransform(obj.optJSONObject(KEY_TRANSFORM)),
            colorAdjust = decodeColorAdjust(obj.optJSONObject(KEY_COLOR_ADJUST)),
            transitionOut = decodeTransition(obj.optJSONObject(KEY_TRANSITION_OUT)),
            audioEnhance = decodeAudioEnhance(obj.optJSONObject(KEY_AUDIO_ENHANCE)),
            keyframes = decodeKeyframes(obj.optJSONObject(KEY_KEYFRAMES)),
            speedCurve = decodeSpeedCurve(obj.optJSONObject(KEY_SPEED_CURVE)),
        )
        TYPE_STILL -> ClipSegment.Still(
            id = id,
            source = source,
            durationMillis = obj.optLong(KEY_DURATION, -1L),
            disabled = obj.optBoolean(KEY_DISABLED, false),
            transform = decodeTransform(obj.optJSONObject(KEY_TRANSFORM)),
            colorAdjust = decodeColorAdjust(obj.optJSONObject(KEY_COLOR_ADJUST)),
            transitionOut = decodeTransition(obj.optJSONObject(KEY_TRANSITION_OUT)),
            keyframes = decodeKeyframes(obj.optJSONObject(KEY_KEYFRAMES)),
        )
        // 认不出的种类直接丢掉这一段。当成视频或图片都是猜，而猜出来的东西
        // 会以「用户自己加的那张图不见了」的形式呈现
        else -> return null
    }
    return sanitizeClipSegment(segment)
}

private fun decodeAudioSegment(obj: JSONObject): ClipAudioSegment? {
    val source = decodeSource(obj.optJSONObject(KEY_SOURCE)) ?: return null
    val id = obj.optString(KEY_ID, "").ifBlank { java.util.UUID.randomUUID().toString() }
    val raw = ClipAudioSegment(
        id = id,
        source = source,
        range = ClipRange(obj.optLong(KEY_IN, -1L), obj.optLong(KEY_OUT, -1L)),
        startAtMillis = obj.optLong(KEY_START_AT, 0L),
        volume = if (obj.has(KEY_VOLUME)) obj.optDouble(KEY_VOLUME, ClipProject.DEFAULT_VOLUME.toDouble()).toFloat() else ClipProject.DEFAULT_VOLUME,
        muted = obj.optBoolean(KEY_MUTED, false),
        fadeInMillis = obj.optLong(KEY_FADE_IN, 0L),
        fadeOutMillis = obj.optLong(KEY_FADE_OUT, 0L),
        disabled = obj.optBoolean(KEY_DISABLED, false),
        anchorSegmentId = obj.optString(KEY_ANCHOR_SEGMENT_ID, "").takeIf { it.isNotBlank() },
        anchorOffsetMillis = obj.optLong(KEY_ANCHOR_OFFSET_MS, 0L),
        audioEnhance = decodeAudioEnhance(obj.optJSONObject(KEY_AUDIO_ENHANCE)),
        keyframes = decodeKeyframes(obj.optJSONObject(KEY_KEYFRAMES)),
        ducking = decodeAudioDucking(obj.optJSONObject(KEY_DUCKING)),
    )
    return sanitizeClipAudioSegment(raw)
}

private fun decodeSource(obj: JSONObject?): ClipSource? {
    obj ?: return null
    val kind = ClipSourceKind.fromKey(obj.optString(KEY_KIND)) ?: return null
    val ref = obj.optString(KEY_REF)
    return sanitizeClipSource(ClipSource(kind, ref))
}

private fun encodeSource(source: ClipSource): JSONObject = JSONObject()
    .put(KEY_KIND, source.kind.key)
    .put(KEY_REF, source.ref)

/**
 * 项目名在落盘前抹平换行、去掉首尾空白并截断。
 *
 * 这两件事都**只影响观感**，所以在这里默默做掉，不弹窗打扰用户。
 */
internal fun cleanProjectName(name: String): String =
    name.replace(Regex("[\\r\\n\\t]+"), " ")
        .replace(Regex(" {2,}"), " ")
        .trim()
        .take(ClipProject.MAX_NAME_LENGTH)
