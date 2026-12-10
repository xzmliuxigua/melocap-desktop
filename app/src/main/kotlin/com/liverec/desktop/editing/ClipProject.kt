package com.liverec.desktop.editing

import org.json.JSONArray
import org.json.JSONObject

/**
 * 剪辑专区的一个项目：**一条视频轨**。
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
 * ## 音乐轨已废弃
 *
 * Android 端曾经有独立音频轨，后来在剪映风格精简中整条拆掉了。桌面端不带它——
 * 带上就是一个没有界面入口、却要在导出层多写一整条时间线的死代码。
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
data class ClipProject(
    val name: String,
    val segments: List<ClipSegment> = emptyList(),
    val createdAtMillis: Long = 0L,
    val updatedAtMillis: Long = 0L,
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
    }
}

fun sanitizeVolume(volume: Float): Float =
    if (volume.isFinite()) volume.coerceIn(ClipProject.MIN_VOLUME, ClipProject.MAX_VOLUME) else ClipProject.DEFAULT_VOLUME

fun sanitizeSpeed(speed: Float): Float =
    if (speed.isFinite()) speed.coerceIn(ClipProject.MIN_SPEED, ClipProject.MAX_SPEED) else ClipProject.DEFAULT_SPEED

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
    ) : ClipSegment {
        val inMillis: Long get() = range.startMillis
        val outMillis: Long get() = range.endMillis
        val sourceDurationMillis: Long get() = (range.endMillis - range.startMillis).coerceAtLeast(0L)
        override val durationMillis: Long
            get() = scaledDurationMillis(sourceDurationMillis, speed)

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
                ClipSegment.Video(
                    id = id,
                    source = source,
                    range = ClipRange(start, segment.outMillis),
                    volume = sanitizeVolume(segment.volume),
                    muted = segment.muted,
                    speed = sanitizeSpeed(segment.speed),
                    reversed = segment.reversed,
                    disabled = segment.disabled,
                )
            }
        }
        is ClipSegment.Still -> {
            if (source.kind != ClipSourceKind.FILE) return null
            ClipSegment.Still(
                id = id,
                source = source,
                durationMillis = segment.durationMillis.coerceIn(
                    ClipProject.MIN_STILL_MILLIS,
                    ClipProject.MAX_STILL_MILLIS,
                ),
                disabled = segment.disabled,
            )
        }
    }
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
private const val TYPE_VIDEO = "video"
private const val TYPE_STILL = "still"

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
            }
            is ClipSegment.Still -> {
                obj
                    .put(KEY_TYPE, TYPE_STILL)
                    .put(KEY_DURATION, s.durationMillis)
                if (s.disabled) {
                    obj.put(KEY_DISABLED, true)
                }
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

    val createdAt = json.optLong(KEY_CREATED_AT, 0L)
    val updatedAt = json.optLong(KEY_UPDATED_AT, createdAt)

    return ClipProject(
        name = json.optString(KEY_NAME, ""),
        segments = segments,
        createdAtMillis = createdAt,
        updatedAtMillis = updatedAt,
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
        )
        TYPE_STILL -> ClipSegment.Still(
            id = id,
            source = source,
            durationMillis = obj.optLong(KEY_DURATION, -1L),
            disabled = obj.optBoolean(KEY_DISABLED, false),
        )
        // 认不出的种类直接丢掉这一段。当成视频或图片都是猜，而猜出来的东西
        // 会以「用户自己加的那张图不见了」的形式呈现
        else -> return null
    }
    return sanitizeClipSegment(segment)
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
