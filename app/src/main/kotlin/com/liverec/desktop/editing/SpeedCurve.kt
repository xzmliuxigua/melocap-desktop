package com.liverec.desktop.editing

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.expm1
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * 剪映风格曲线变速预设类型。
 */
enum class SpeedCurvePreset(val key: String, val labelZh: String) {
    NONE("none", "无"),
    MONTAGE("montage", "蒙太奇"),
    HERO_MOMENT("hero_moment", "英雄时刻"),
    BULLET_TIME("bullet_time", "子弹时间"),
    JUMP_CUT("jump_cut", "跳切"),
    FLASH_IN("flash_in", "闪入"),
    FLASH_OUT("flash_out", "闪出"),
    CUSTOM("custom", "自定义");

    companion object {
        fun fromKey(key: String?): SpeedCurvePreset {
            val cleaned = key?.trim()?.takeIf { it.isNotEmpty() } ?: return CUSTOM
            return entries.firstOrNull {
                it.key.equals(cleaned, ignoreCase = true) || it.name.equals(cleaned, ignoreCase = true)
            } ?: CUSTOM
        }
    }
}

/**
 * 变速曲线控制点。
 *
 * @property normSource 归一化源素材进度 `[0f..1f]`。
 * @property speed 该点瞬时倍速 `[ClipSpeedCurve.MIN_CURVE_SPEED..ClipSpeedCurve.MAX_CURVE_SPEED]`。
 */
data class SpeedCurvePoint(
    val normSource: Float,
    val speed: Float,
)

/**
 * 音频自适应 `atempo` 切块规划项。
 *
 * 平直段合并为单块减少接缝，斜坡段按最大倍速步进细分，确保总输出时长与视频 `setpts` 严格对齐。
 */
data class AudioTempoChunk(
    val sourceStartSec: Double,
    val sourceEndSec: Double,
    val outputDurationSec: Double,
    val effectiveSpeed: Double,
)

/**
 * 分段线性速度曲线 $v(u)$（$u \in [0, 1]$）及其闭式解析对数积分双向时间映射：
 *
 * $$t(u) = D \int_0^u \frac{d\xi}{v(\xi)}, \quad
 * \int_{u_i}^{u} \frac{d\xi}{v_i + k_i(\xi - u_i)} = \frac{1}{k_i}\ln\!\left(\frac{v(u)}{v_i}\right)$$
 *
 * 反向映射 $t \mapsto u$ 同样具备闭式指数解，双向往返精度达 `Double` 机器精度。
 */
data class ClipSpeedCurve(
    val preset: SpeedCurvePreset = SpeedCurvePreset.CUSTOM,
    val points: List<SpeedCurvePoint>,
) {
    /** 所有控制点均接近 1.0x（等价于不变速）。 */
    val isFlat: Boolean
        get() = sanitized().points.all { abs(it.speed - 1f) < 0.0005f }

    /**
     * 归一化曲线控制点：
     * - 丢弃非有限值，将 `normSource` 夹紧至 `0f..1f`、`speed` 夹紧至 `[MIN_CURVE_SPEED, MAX_CURVE_SPEED]`；
     * - 按 `normSource` 严格升序去重，并强制补齐 `0f` 与 `1f` 首尾锚点。
     */
    fun sanitized(): ClipSpeedCurve {
        val cleaned = points
            .asSequence()
            .filter { it.normSource.isFinite() && it.speed.isFinite() }
            .map { pt ->
                val rawU = pt.normSource.coerceIn(0f, 1f)
                val snappedU = when {
                    rawU <= U_EPSILON -> 0f
                    rawU >= 1f - U_EPSILON -> 1f
                    else -> rawU
                }
                SpeedCurvePoint(
                    normSource = snappedU,
                    speed = pt.speed.coerceIn(MIN_CURVE_SPEED, MAX_CURVE_SPEED),
                )
            }
            .sortedBy { it.normSource }
            .toList()

        if (cleaned.isEmpty()) {
            return ClipSpeedCurve(
                preset = preset,
                points = listOf(SpeedCurvePoint(0f, 1f), SpeedCurvePoint(1f, 1f)),
            )
        }

        val deduped = ArrayList<SpeedCurvePoint>(cleaned.size + 2)
        for (pt in cleaned) {
            if (deduped.isNotEmpty() && abs(pt.normSource - deduped.last().normSource) <= U_EPSILON) {
                val anchorU = when {
                    deduped.last().normSource == 0f -> 0f
                    pt.normSource == 1f -> 1f
                    else -> pt.normSource
                }
                deduped[deduped.lastIndex] = SpeedCurvePoint(anchorU, pt.speed)
            } else {
                deduped += pt
            }
        }

        if (deduped.first().normSource > 0f) {
            deduped.add(0, SpeedCurvePoint(0f, deduped.first().speed))
        }
        if (deduped.last().normSource < 1f) {
            deduped.add(SpeedCurvePoint(1f, deduped.last().speed))
        }
        if (deduped.size < 2) {
            val v = deduped.first().speed
            return ClipSpeedCurve(
                preset = preset,
                points = listOf(SpeedCurvePoint(0f, v), SpeedCurvePoint(1f, v)),
            )
        }
        return ClipSpeedCurve(preset = preset, points = deduped)
    }

    /** 给定源素材时长（毫秒），计算变速后的成片输出时长（毫秒，Double 精度）。 */
    fun outputDurationMillis(sourceDurationMillis: Double): Double {
        if (!sourceDurationMillis.isFinite() || sourceDurationMillis <= 0.0) return 0.0
        val pts = sanitized().points
        return sourceDurationMillis * totalNormalizedIntegral(pts)
    }

    /** 给定源素材时长（毫秒），计算变速后的成片输出时长（毫秒）。 */
    fun outputDurationMillis(sourceDurationMillis: Long): Long {
        if (sourceDurationMillis <= 0L) return 0L
        return outputDurationMillis(sourceDurationMillis.toDouble()).roundToLong().coerceAtLeast(1L)
    }

    /** 源偏移 -> 时间线输出偏移（Double 精度闭式对数积分）。 */
    fun sourceToTimelineMillis(sourceOffsetMillis: Double, sourceDurationMillis: Double): Double {
        if (!sourceDurationMillis.isFinite() || sourceDurationMillis <= 0.0) return 0.0
        if (!sourceOffsetMillis.isFinite() || sourceOffsetMillis <= 0.0) return 0.0
        val pts = sanitized().points
        val uTarget = (sourceOffsetMillis / sourceDurationMillis).coerceIn(0.0, 1.0)
        if (uTarget >= 1.0) return sourceDurationMillis * totalNormalizedIntegral(pts)

        var acc = 0.0
        for (i in 0 until pts.lastIndex) {
            val u0 = pts[i].normSource.toDouble()
            val u1 = pts[i + 1].normSource.toDouble()
            val v0 = pts[i].speed.toDouble()
            val v1 = pts[i + 1].speed.toDouble()
            if (uTarget <= u1) {
                acc += segmentIntegral(u0, u1, v0, v1, uTarget)
                break
            } else {
                acc += segmentIntegral(u0, u1, v0, v1, u1)
            }
        }
        return sourceDurationMillis * acc
    }

    /** 源偏移 -> 时间线输出偏移（毫秒）。 */
    fun sourceToTimelineMillis(sourceOffsetMillis: Long, sourceDurationMillis: Long): Long {
        if (sourceDurationMillis <= 0L || sourceOffsetMillis <= 0L) return 0L
        if (sourceOffsetMillis >= sourceDurationMillis) return outputDurationMillis(sourceDurationMillis)
        val outMax = outputDurationMillis(sourceDurationMillis)
        return sourceToTimelineMillis(sourceOffsetMillis.toDouble(), sourceDurationMillis.toDouble())
            .roundToLong()
            .coerceIn(0L, outMax)
    }

    /** 时间线输出偏移 -> 源偏移（Double 精度闭式指数反演）。 */
    fun timelineToSourceMillis(timelineOffsetMillis: Double, sourceDurationMillis: Double): Double {
        if (!sourceDurationMillis.isFinite() || sourceDurationMillis <= 0.0) return 0.0
        if (!timelineOffsetMillis.isFinite() || timelineOffsetMillis <= 0.0) return 0.0
        val pts = sanitized().points
        val targetIntegral = timelineOffsetMillis / sourceDurationMillis
        var acc = 0.0

        for (i in 0 until pts.lastIndex) {
            val u0 = pts[i].normSource.toDouble()
            val u1 = pts[i + 1].normSource.toDouble()
            val v0 = pts[i].speed.toDouble()
            val v1 = pts[i + 1].speed.toDouble()
            val segI = segmentIntegral(u0, u1, v0, v1, u1)
            if (targetIntegral <= acc + segI || i == pts.lastIndex - 1) {
                val remI = (targetIntegral - acc).coerceIn(0.0, segI)
                val u = invertSegmentIntegral(u0, u1, v0, v1, remI)
                return (u * sourceDurationMillis).coerceIn(0.0, sourceDurationMillis)
            }
            acc += segI
        }
        return sourceDurationMillis
    }

    /** 时间线输出偏移 -> 源偏移（毫秒）。 */
    fun timelineToSourceMillis(timelineOffsetMillis: Long, sourceDurationMillis: Long): Long {
        if (sourceDurationMillis <= 0L || timelineOffsetMillis <= 0L) return 0L
        val totalOut = outputDurationMillis(sourceDurationMillis)
        if (timelineOffsetMillis >= totalOut) return sourceDurationMillis
        return timelineToSourceMillis(timelineOffsetMillis.toDouble(), sourceDurationMillis.toDouble())
            .roundToLong()
            .coerceIn(0L, sourceDurationMillis)
    }

    /** 查询归一化源位置 [u] 处的瞬时倍速。 */
    fun speedAtNormSource(u: Float): Float {
        val pts = sanitized().points
        val cu = if (u.isFinite()) u.coerceIn(0f, 1f) else 0f
        if (cu <= pts.first().normSource) return pts.first().speed
        if (cu >= pts.last().normSource) return pts.last().speed
        for (i in 0 until pts.lastIndex) {
            val p0 = pts[i]
            val p1 = pts[i + 1]
            if (cu >= p0.normSource && cu <= p1.normSource) {
                val span = (p1.normSource - p0.normSource).toDouble()
                if (span <= 0.0) return p1.speed
                val frac = (cu.toDouble() - p0.normSource.toDouble()) / span
                return (p0.speed.toDouble() + (p1.speed.toDouble() - p0.speed.toDouble()) * frac)
                    .toFloat()
                    .coerceIn(MIN_CURVE_SPEED, MAX_CURVE_SPEED)
            }
        }
        return pts.last().speed
    }

    fun speedAtSourceMillis(sourceOffsetMillis: Long, sourceDurationMillis: Long): Float {
        if (sourceDurationMillis <= 0L) return speedAtNormSource(0f)
        val u = (sourceOffsetMillis.toDouble() / sourceDurationMillis.toDouble()).toFloat().coerceIn(0f, 1f)
        return speedAtNormSource(u)
    }

    /** 整段等效平均倍速（源时长 / 输出时长）。 */
    fun averageSpeed(): Float {
        val pts = sanitized().points
        val integral = totalNormalizedIntegral(pts)
        if (integral <= 1e-9) return 1f
        return (1.0 / integral).toFloat().coerceIn(MIN_CURVE_SPEED, MAX_CURVE_SPEED)
    }

    /**
     * 截取源区间 `[uStart, uEnd]` 并重归一化到 `[0, 1]`（精确插值端点速度）；
     * 当 [reversed] 为 `true` 时，对子区间曲线执行 `u -> 1 - u` 镜像，保证倒放多段 FLV 分片拼接无缝衔接。
     */
    fun sliceForSubRange(
        uStart: Float,
        uEnd: Float,
        reversed: Boolean = false,
    ): ClipSpeedCurve {
        val clean = sanitized()
        val a = if (uStart.isFinite()) uStart.coerceIn(0f, 1f) else 0f
        val b = if (uEnd.isFinite()) uEnd.coerceIn(0f, 1f) else 1f
        val span = (b - a).toDouble()
        if (span <= 1e-6) {
            val v = clean.speedAtNormSource(a)
            return ClipSpeedCurve(
                preset = SpeedCurvePreset.CUSTOM,
                points = listOf(SpeedCurvePoint(0f, v), SpeedCurvePoint(1f, v)),
            )
        }
        val vStart = clean.speedAtNormSource(a)
        val vEnd = clean.speedAtNormSource(b)

        val forwardPts = ArrayList<SpeedCurvePoint>(clean.points.size + 2)
        forwardPts += SpeedCurvePoint(0f, vStart)
        for (pt in clean.points) {
            if (pt.normSource > a + U_EPSILON && pt.normSource < b - U_EPSILON) {
                val uNorm = ((pt.normSource.toDouble() - a.toDouble()) / span).toFloat().coerceIn(0f, 1f)
                forwardPts += SpeedCurvePoint(uNorm, pt.speed)
            }
        }
        forwardPts += SpeedCurvePoint(1f, vEnd)

        val finalPts = if (!reversed) {
            forwardPts
        } else {
            forwardPts.asReversed().map { pt ->
                SpeedCurvePoint((1f - pt.normSource).coerceIn(0f, 1f), pt.speed)
            }
        }
        val nextPreset = if (!reversed && a <= U_EPSILON && b >= 1f - U_EPSILON) {
            clean.preset
        } else {
            SpeedCurvePreset.CUSTOM
        }
        return ClipSpeedCurve(preset = nextPreset, points = finalPts).sanitized()
    }

    /**
     * 利用闭式对数公式生成 FFmpeg `setpts` 分段半开区间表达式。
     *
     * 单点源时间 `T = (PTS-STARTPTS)*TB`，归一化进度 `u = T/D`；
     * 每段对数参数以 `max(0.0001, ...)` 兜底，避免 FFmpeg 急切求值在区间外产生 `NaN`。
     */
    fun buildFfmpegSetptsExpression(sourceDurationSeconds: Double): String {
        if (!sourceDurationSeconds.isFinite() || sourceDurationSeconds <= 1e-6) {
            return "PTS-STARTPTS"
        }
        val pts = sanitized().points
        // 恒定单速快捷路径
        val firstSpeed = pts.first().speed.toDouble()
        if (pts.all { abs(it.speed.toDouble() - firstSpeed) < 1e-4 }) {
            return if (abs(firstSpeed - 1.0) < 1e-4) {
                "PTS-STARTPTS"
            } else {
                "(PTS-STARTPTS)/${formatCurveNum(firstSpeed)}"
            }
        }

        val dStr = formatCurveNum(sourceDurationSeconds)
        val uExpr = "((PTS-STARTPTS)*TB/$dStr)"
        val sb = StringBuilder(pts.size * 120)
        sb.append('(')

        // u < 0 保护分支（通常 PTS >= STARTPTS，保单调）
        val headSlope = sourceDurationSeconds / pts.first().speed.toDouble()
        sb.append("lt(").append(uExpr).append(",0)*(").append(uExpr).append('*').append(formatCurveNum(headSlope)).append(')')

        var cumOutSec = 0.0
        for (i in 0 until pts.lastIndex) {
            val u0 = pts[i].normSource.toDouble()
            val u1 = pts[i + 1].normSource.toDouble()
            val du = u1 - u0
            if (du <= 0.0) continue
            val v0 = pts[i].speed.toDouble()
            val v1 = pts[i + 1].speed.toDouble()

            val u0Str = formatCurveNum(u0)
            val u1Str = formatCurveNum(u1)
            val cStr = formatCurveNum(cumOutSec)
            val duExpr = if (u0 == 0.0) uExpr else "($uExpr-$u0Str)"

            sb.append("+gte(").append(uExpr).append(',').append(u0Str)
                .append(")*lt(").append(uExpr).append(',').append(u1Str).append(")*(")

            if (abs(v1 - v0) < 1e-4) {
                val vMid = 0.5 * (v0 + v1)
                val secPerU = sourceDurationSeconds / vMid
                sb.append(cStr).append('+').append(formatCurveNum(secPerU)).append('*').append(duExpr)
            } else {
                val k = (v1 - v0) / du
                val coeff = sourceDurationSeconds / k
                val r = k / v0
                sb.append(cStr)
                    .append("+(").append(formatCurveNum(coeff)).append(")*log(max(0.0001,1+(")
                    .append(formatCurveNum(r)).append(")*").append(duExpr).append("))")
            }
            sb.append(')')

            cumOutSec += sourceDurationSeconds * segmentIntegral(u0, u1, v0, v1, u1)
        }

        // u >= 1 尾帧延续分支（以尾速顺延，避免末帧 PTS 冻结）
        val tailSlope = sourceDurationSeconds / pts.last().speed.toDouble()
        sb.append("+gte(").append(uExpr).append(",1)*(")
            .append(formatCurveNum(cumOutSec)).append('+').append(formatCurveNum(tailSlope))
            .append("*(").append(uExpr).append("-1))")

        sb.append(")/TB")
        return sb.toString()
    }

    /**
     * 生成音频自适应 `atempo` 切块计划：
     * - 平直段输出单块；
     * - 斜坡段按 [maxSpeedRatioStep] 几何等比细分（受 [minChunkMs] 下限保护）；
     * - 最终输出时长总和 `sum(outputDurationSec) * 1000` 精确对齐 [outputDurationMillis]。
     */
    fun planAudioAtempoChunks(
        sourceDurationMillis: Long,
        maxSpeedRatioStep: Double = 1.12,
        minChunkMs: Long = 80L,
    ): List<AudioTempoChunk> {
        if (sourceDurationMillis <= 0L) return emptyList()
        val pts = sanitized().points
        val totalSrcSec = sourceDurationMillis.toDouble() / 1000.0
        val safeRatioStep = maxSpeedRatioStep.coerceAtLeast(1.01)
        val safeMinChunkSec = minChunkMs.coerceAtLeast(1L).toDouble() / 1000.0
        val chunks = ArrayList<AudioTempoChunk>()

        for (i in 0 until pts.lastIndex) {
            val u0 = pts[i].normSource.toDouble()
            val u1 = pts[i + 1].normSource.toDouble()
            val v0 = pts[i].speed.toDouble()
            val v1 = pts[i + 1].speed.toDouble()
            val segSrcStart = u0 * totalSrcSec
            val segSrcEnd = u1 * totalSrcSec
            val segSrcDur = segSrcEnd - segSrcStart
            if (segSrcDur <= 1e-9) continue

            val ratio = maxOf(v0, v1) / minOf(v0, v1)
            val boundaries = if (ratio <= safeRatioStep || abs(v1 - v0) < 1e-4 || segSrcDur <= safeMinChunkSec * 1.5) {
                doubleArrayOf(u0, u1)
            } else {
                val needed = ceil(ln(ratio) / ln(safeRatioStep)).toInt().coerceAtLeast(2)
                val rawBoundaries = ArrayList<Double>(needed + 1)
                rawBoundaries += u0
                for (k in 1 until needed) {
                    val vk = v0 * (v1 / v0).pow(k.toDouble() / needed.toDouble())
                    val uk = (u0 + (u1 - u0) * ((vk - v0) / (v1 - v0))).coerceIn(u0, u1)
                    if (uk > rawBoundaries.last() + 1e-9) {
                        rawBoundaries += uk
                    }
                }
                rawBoundaries += u1
                mergeShortBoundaries(rawBoundaries, totalSrcSec, safeMinChunkSec)
            }

            for (k in 0 until boundaries.lastIndex) {
                val bu0 = boundaries[k]
                val bu1 = boundaries[k + 1]
                val cStart = bu0 * totalSrcSec
                val cEnd = bu1 * totalSrcSec
                val cSrcDur = cEnd - cStart
                if (cSrcDur <= 1e-9) continue
                val tOut0 = sourceToTimelineMillis(cStart * 1000.0, sourceDurationMillis.toDouble()) / 1000.0
                val tOut1 = sourceToTimelineMillis(cEnd * 1000.0, sourceDurationMillis.toDouble()) / 1000.0
                val cOutDur = (tOut1 - tOut0).coerceAtLeast(1e-6)
                val effSpeed = (cSrcDur / cOutDur).coerceIn(MIN_CURVE_SPEED.toDouble(), MAX_CURVE_SPEED.toDouble())
                chunks += AudioTempoChunk(
                    sourceStartSec = cStart,
                    sourceEndSec = cEnd,
                    outputDurationSec = cOutDur,
                    effectiveSpeed = effSpeed,
                )
            }
        }

        if (chunks.isEmpty()) return emptyList()

        // 将尾块吸收 <= 0.5ms 的整毫秒取整残差，使 sum(outputDurationSec)*1000 严格等于 outputDurationMillis
        val targetOutSec = outputDurationMillis(sourceDurationMillis).toDouble() / 1000.0
        val currentSumSec = chunks.sumOf { it.outputDurationSec }
        val residualSec = targetOutSec - currentSumSec
        if (abs(residualSec) > 1e-12) {
            val last = chunks.last()
            val adjustedOut = last.outputDurationSec + residualSec
            if (adjustedOut > 1e-6) {
                val lastSrcDur = last.sourceEndSec - last.sourceStartSec
                val adjustedSpeed = (lastSrcDur / adjustedOut)
                    .coerceIn(MIN_CURVE_SPEED.toDouble(), MAX_CURVE_SPEED.toDouble())
                chunks[chunks.lastIndex] = last.copy(
                    outputDurationSec = adjustedOut,
                    effectiveSpeed = adjustedSpeed,
                )
            }
        }
        return chunks
    }

    companion object {
        const val MIN_CURVE_SPEED: Float = 0.15f
        const val MAX_CURVE_SPEED: Float = 8.0f
        private const val U_EPSILON: Float = 1e-4f

        /** 返回剪映 6 套经典预设曲线控制点（`NONE`/`CUSTOM` 返回恒定 1x）。 */
        fun presetPoints(preset: SpeedCurvePreset): List<SpeedCurvePoint> = when (preset) {
            SpeedCurvePreset.NONE, SpeedCurvePreset.CUSTOM -> listOf(
                SpeedCurvePoint(0f, 1f),
                SpeedCurvePoint(1f, 1f),
            )
            SpeedCurvePreset.MONTAGE -> listOf(
                SpeedCurvePoint(0f, 0.5f),
                SpeedCurvePoint(0.20f, 0.5f),
                SpeedCurvePoint(0.45f, 3.5f),
                SpeedCurvePoint(0.55f, 3.5f),
                SpeedCurvePoint(0.80f, 0.6f),
                SpeedCurvePoint(1f, 0.6f),
            )
            SpeedCurvePreset.HERO_MOMENT -> listOf(
                SpeedCurvePoint(0f, 3.0f),
                SpeedCurvePoint(0.25f, 3.0f),
                SpeedCurvePoint(0.40f, 0.35f),
                SpeedCurvePoint(0.65f, 0.35f),
                SpeedCurvePoint(0.80f, 3.0f),
                SpeedCurvePoint(1f, 3.0f),
            )
            SpeedCurvePreset.BULLET_TIME -> listOf(
                SpeedCurvePoint(0f, 1.5f),
                SpeedCurvePoint(0.20f, 1.5f),
                SpeedCurvePoint(0.35f, 0.25f),
                SpeedCurvePoint(0.65f, 0.25f),
                SpeedCurvePoint(0.80f, 1.5f),
                SpeedCurvePoint(1f, 1.5f),
            )
            SpeedCurvePreset.JUMP_CUT -> listOf(
                SpeedCurvePoint(0f, 3.0f),
                SpeedCurvePoint(0.20f, 0.5f),
                SpeedCurvePoint(0.40f, 3.5f),
                SpeedCurvePoint(0.60f, 0.5f),
                SpeedCurvePoint(0.80f, 3.5f),
                SpeedCurvePoint(1f, 0.6f),
            )
            SpeedCurvePreset.FLASH_IN -> listOf(
                SpeedCurvePoint(0f, 5.0f),
                SpeedCurvePoint(0.22f, 1.0f),
                SpeedCurvePoint(1f, 1.0f),
            )
            SpeedCurvePreset.FLASH_OUT -> listOf(
                SpeedCurvePoint(0f, 1.0f),
                SpeedCurvePoint(0.78f, 1.0f),
                SpeedCurvePoint(1f, 5.0f),
            )
        }

        fun fromPreset(preset: SpeedCurvePreset): ClipSpeedCurve =
            ClipSpeedCurve(preset = preset, points = presetPoints(preset)).sanitized()

        private fun totalNormalizedIntegral(pts: List<SpeedCurvePoint>): Double {
            var acc = 0.0
            for (i in 0 until pts.lastIndex) {
                acc += segmentIntegral(
                    u0 = pts[i].normSource.toDouble(),
                    u1 = pts[i + 1].normSource.toDouble(),
                    v0 = pts[i].speed.toDouble(),
                    v1 = pts[i + 1].speed.toDouble(),
                    uTarget = pts[i + 1].normSource.toDouble(),
                )
            }
            return acc
        }

        /**
         * 精确计算 $\int_{u_0}^{u_{\text{target}}} \frac{du}{v_0 + k(u - u_0)}$。
         * 当相对变化率 $|\delta| < 10^{-5}$ 时切入二阶泰勒展开避免相消误差。
         */
        private fun segmentIntegral(
            u0: Double,
            u1: Double,
            v0: Double,
            v1: Double,
            uTarget: Double,
        ): Double {
            val duFull = u1 - u0
            val du = (uTarget - u0).coerceIn(0.0, duFull)
            if (duFull <= 0.0 || du <= 0.0) return 0.0
            val k = (v1 - v0) / duFull
            val vAt = v0 + k * du
            val relDelta = (vAt - v0) / v0
            return if (abs(relDelta) < 1e-5) {
                (du / v0) * (1.0 - 0.5 * relDelta + (relDelta * relDelta) / 3.0)
            } else {
                (du / (vAt - v0)) * ln(vAt / v0)
            }
        }

        /**
         * 闭式反演 $\Delta I(u) = \Delta y \implies u = u_0 + \frac{v_0}{k}\,\mathrm{expm1}(k \Delta y)$。
         */
        private fun invertSegmentIntegral(
            u0: Double,
            u1: Double,
            v0: Double,
            v1: Double,
            deltaIntegral: Double,
        ): Double {
            val duFull = u1 - u0
            if (duFull <= 0.0 || deltaIntegral <= 0.0) return u0
            val k = (v1 - v0) / duFull
            val x = k * deltaIntegral
            val du = if (abs(x) < 1e-5) {
                v0 * deltaIntegral * (1.0 + 0.5 * x + (x * x) / 6.0)
            } else {
                (v0 / k) * expm1(x)
            }
            return (u0 + du).coerceIn(u0, u1)
        }

        private fun mergeShortBoundaries(
            raw: List<Double>,
            totalSrcSec: Double,
            minChunkSec: Double,
        ): DoubleArray {
            if (raw.size <= 2) return raw.toDoubleArray()
            val merged = ArrayList<Double>(raw.size)
            merged += raw.first()
            val endU = raw.last()
            for (k in 1 until raw.lastIndex) {
                val u = raw[k]
                val prevDur = (u - merged.last()) * totalSrcSec
                val remDur = (endU - u) * totalSrcSec
                if (prevDur >= minChunkSec && remDur >= minChunkSec) {
                    merged += u
                }
            }
            merged += endU
            return merged.toDoubleArray()
        }

        private fun formatCurveNum(value: Double): String {
            if (!value.isFinite() || abs(value) < 1e-9) return "0"
            val raw = String.format(Locale.US, "%.6f", value).trimEnd('0').trimEnd('.')
            return if (raw.isEmpty() || raw == "-0") "0" else raw
        }
    }
}

fun encodeSpeedCurve(curve: ClipSpeedCurve?): JSONObject? {
    if (curve == null) return null
    val clean = curve.sanitized()
    if (clean.preset == SpeedCurvePreset.NONE && clean.isFlat) return null
    val arr = JSONArray()
    for (pt in clean.points) {
        arr.put(
            JSONObject()
                .put("normSource", pt.normSource.toDouble())
                .put("speed", pt.speed.toDouble()),
        )
    }
    return JSONObject()
        .put("preset", clean.preset.key)
        .put("points", arr)
}

fun decodeSpeedCurve(obj: JSONObject?): ClipSpeedCurve? {
    if (obj == null) return null
    val preset = SpeedCurvePreset.fromKey(obj.optString("preset", null))
    val arr = obj.optJSONArray("points")
    val parsed = ArrayList<SpeedCurvePoint>()
    if (arr != null) {
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val u = when {
                item.has("normSource") -> item.optDouble("normSource", Double.NaN).toFloat()
                item.has("u") -> item.optDouble("u", Double.NaN).toFloat()
                else -> Float.NaN
            }
            val speed = item.optDouble("speed", Double.NaN).toFloat()
            if (u.isFinite() && speed.isFinite()) {
                parsed += SpeedCurvePoint(u, speed)
            }
        }
    }
    if (parsed.isEmpty()) {
        return when (preset) {
            SpeedCurvePreset.NONE, SpeedCurvePreset.CUSTOM -> null
            else -> ClipSpeedCurve.fromPreset(preset)
        }
    }
    val clean = ClipSpeedCurve(preset = preset, points = parsed).sanitized()
    if (clean.preset == SpeedCurvePreset.NONE && clean.isFlat) return null
    return clean
}
