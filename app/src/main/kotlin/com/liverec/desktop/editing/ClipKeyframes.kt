package com.liverec.desktop.editing

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * 关键帧支持的属性轨道（覆盖位置、缩放、旋转、不透明度与音量）。
 */
enum class KeyframeProperty(
    val key: String,
    val labelZh: String,
    val minValue: Float,
    val maxValue: Float,
) {
    OFFSET_X("offsetX", "水平位置", -1f, 1f),
    OFFSET_Y("offsetY", "垂直位置", -1f, 1f),
    SCALE("scale", "缩放", 0.05f, 4f),
    ROTATION("rotation", "旋转", -360f, 360f),
    OPACITY("opacity", "不透明度", 0f, 1f),
    VOLUME("volume", "音量", 0f, 2f);

    val defaultValue: Float
        get() = when (this) {
            OFFSET_X, OFFSET_Y, ROTATION -> 0f
            SCALE, OPACITY, VOLUME -> 1f
        }

    fun clamp(value: Float, fallback: Float = defaultValue): Float {
        if (!value.isFinite()) return fallback.coerceIn(minValue, maxValue)
        val clamped = value.coerceIn(minValue, maxValue)
        return if (abs(clamped) < 1e-6f) 0f else clamped
    }

    companion object {
        fun fromKey(key: String?): KeyframeProperty? {
            val cleaned = key?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return entries.firstOrNull {
                it.key.equals(cleaned, ignoreCase = true) || it.name.equals(cleaned, ignoreCase = true)
            }
        }
    }
}

/**
 * 关键帧段间插值缓动曲线。
 */
enum class KeyframeEasing(val key: String, val labelZh: String) {
    LINEAR("linear", "线性"),
    EASE_IN("ease_in", "缓入"),
    EASE_OUT("ease_out", "缓出"),
    EASE_IN_OUT("ease_in_out", "缓入缓出");

    fun apply(t: Float): Float {
        val u = if (t.isFinite()) t.coerceIn(0f, 1f) else 0f
        return when (this) {
            LINEAR -> u
            EASE_IN -> u * u
            EASE_OUT -> 1f - (1f - u) * (1f - u)
            EASE_IN_OUT -> 3f * u * u - 2f * u * u * u
        }
    }

    companion object {
        fun fromKey(key: String?): KeyframeEasing {
            val cleaned = key?.trim()?.takeIf { it.isNotEmpty() } ?: return LINEAR
            return entries.firstOrNull {
                it.key.equals(cleaned, ignoreCase = true) || it.name.equals(cleaned, ignoreCase = true)
            } ?: LINEAR
        }
    }
}

/** 单个关键帧采样点（[timeMillis] 为相对所属片段起点的局部毫秒数）。 */
data class KeyframePoint(
    val timeMillis: Long,
    val value: Float,
    val easing: KeyframeEasing = KeyframeEasing.LINEAR,
)

/**
 * 片段多属性关键帧集合。
 *
 * 所有计算均为纯函数：实时预览求值与 FFmpeg 滤镜表达式编译共享同一插值数学模型。
 */
data class ClipKeyframes(
    val tracks: Map<KeyframeProperty, List<KeyframePoint>> = emptyMap(),
) {
    val isEmpty: Boolean get() = tracks.values.all { it.isEmpty() }

    fun hasTrack(prop: KeyframeProperty): Boolean = !tracks[prop].isNullOrEmpty()

    fun points(prop: KeyframeProperty): List<KeyframePoint> = tracks[prop].orEmpty()

    /** 返回全部属性轨道的关键帧时刻并集（去重、升序）。 */
    fun allTimesMillis(): List<Long> =
        tracks.values.asSequence().flatten().map { it.timeMillis }.distinct().sorted().toList()

    /**
     * 在局部时刻 [localTimeMillis] 求值：
     * - 0 个关键帧返回 [fallback]；
     * - 1 个关键帧全段恒定为该值；
     * - ≥2 个关键帧首尾夹持，段内按前一点的 [KeyframeEasing] 插值。
     */
    fun evaluate(prop: KeyframeProperty, localTimeMillis: Long, fallback: Float): Float {
        val raw = tracks[prop]
        if (raw.isNullOrEmpty()) return prop.clamp(fallback)
        val pts = ensureSortedPoints(raw)
        if (pts.size == 1) return prop.clamp(pts[0].value)
        if (localTimeMillis <= pts.first().timeMillis) return prop.clamp(pts.first().value)
        if (localTimeMillis >= pts.last().timeMillis) return prop.clamp(pts.last().value)

        // 二分查找满足 pts[lo].timeMillis <= localTimeMillis < pts[lo + 1].timeMillis 的区间
        var lo = 0
        var hi = pts.lastIndex
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (pts[mid].timeMillis <= localTimeMillis) {
                lo = mid
            } else {
                hi = mid
            }
        }
        val p0 = pts[lo]
        val p1 = pts[lo + 1]
        val span = p1.timeMillis - p0.timeMillis
        if (span <= 0L) return prop.clamp(p1.value)
        val rawT = ((localTimeMillis - p0.timeMillis).toDouble() / span.toDouble()).toFloat().coerceIn(0f, 1f)
        val eased = p0.easing.apply(rawT).toDouble()
        val interpolated = (p0.value.toDouble() + (p1.value.toDouble() - p0.value.toDouble()) * eased).toFloat()
        return prop.clamp(interpolated)
    }

    /**
     * 判断当前片段是否存在非零音量输出。
     *
     * 专供导出器判断是否需要走静音占位轨，防止 `baseVolume = 0` 但音量关键帧 > 0 时被误静音。
     */
    fun hasNonZeroVolume(baseVolume: Float): Boolean {
        val volPoints = tracks[KeyframeProperty.VOLUME]
        if (volPoints.isNullOrEmpty()) {
            return baseVolume.isFinite() && baseVolume > VOLUME_EPSILON
        }
        return volPoints.any { it.value.isFinite() && it.value > VOLUME_EPSILON }
    }

    /** 在 [timeMillis] 处新增关键帧；若 [mergeToleranceMs] 内已有关键帧则就地更新其数值与缓动。 */
    fun withPoint(
        prop: KeyframeProperty,
        timeMillis: Long,
        value: Float,
        easing: KeyframeEasing = KeyframeEasing.LINEAR,
        mergeToleranceMs: Long = 20L,
    ): ClipKeyframes {
        val safeTime = timeMillis.coerceAtLeast(0L)
        val safeValue = prop.clamp(value)
        val tol = mergeToleranceMs.coerceAtLeast(0L)
        val existing = ensureSortedPoints(tracks[prop].orEmpty()).toMutableList()

        var bestIdx = -1
        var bestDist = Long.MAX_VALUE
        for (i in existing.indices) {
            val dist = abs(existing[i].timeMillis - safeTime)
            if (dist <= tol && dist < bestDist) {
                bestDist = dist
                bestIdx = i
            }
        }
        if (bestIdx >= 0) {
            existing[bestIdx] = KeyframePoint(
                timeMillis = existing[bestIdx].timeMillis,
                value = safeValue,
                easing = easing,
            )
        } else {
            existing += KeyframePoint(timeMillis = safeTime, value = safeValue, easing = easing)
            existing.sortBy { it.timeMillis }
        }
        val next = LinkedHashMap(tracks)
        next[prop] = existing
        return ClipKeyframes(next)
    }

    /** 移除距 [timeMillis] 不超过 [toleranceMs] 的最近关键帧。 */
    fun removePointNear(
        prop: KeyframeProperty,
        timeMillis: Long,
        toleranceMs: Long = 30L,
    ): ClipKeyframes {
        val existing = tracks[prop] ?: return this
        if (existing.isEmpty()) return this
        val tol = toleranceMs.coerceAtLeast(0L)
        var bestIdx = -1
        var bestDist = Long.MAX_VALUE
        for (i in existing.indices) {
            val dist = abs(existing[i].timeMillis - timeMillis)
            if (dist <= tol && dist < bestDist) {
                bestDist = dist
                bestIdx = i
            }
        }
        if (bestIdx < 0) return this
        val remaining = existing.filterIndexed { index, _ -> index != bestIdx }
        val next = LinkedHashMap(tracks)
        if (remaining.isEmpty()) {
            next.remove(prop)
        } else {
            next[prop] = remaining
        }
        return ClipKeyframes(next)
    }

    /** 将位于 [fromTimeMs] 的关键帧拖拽移动到 [toTimeMs]（夹紧在 `0..maxDurationMs` 内）。 */
    fun movePoint(
        prop: KeyframeProperty,
        fromTimeMs: Long,
        toTimeMs: Long,
        maxDurationMs: Long,
    ): ClipKeyframes {
        val existing = ensureSortedPoints(tracks[prop].orEmpty())
        if (existing.isEmpty()) return this
        val srcIdx = existing.indexOfFirst { it.timeMillis == fromTimeMs }
        if (srcIdx < 0) return this
        val targetTime = if (maxDurationMs > 0L) {
            toTimeMs.coerceIn(0L, maxDurationMs)
        } else {
            toTimeMs.coerceAtLeast(0L)
        }
        val moved = existing[srcIdx].copy(timeMillis = targetTime)
        val rebuilt = ArrayList<KeyframePoint>(existing.size)
        for (i in existing.indices) {
            if (i == srcIdx) continue
            if (existing[i].timeMillis == targetTime) continue
            rebuilt += existing[i]
        }
        rebuilt += moved
        rebuilt.sortBy { it.timeMillis }
        val next = LinkedHashMap(tracks)
        next[prop] = rebuilt
        return ClipKeyframes(next)
    }

    /** 清理非有限值、按时刻升序去重（同刻保留后者），并可选夹紧到 [maxDurationMillis]。 */
    fun sanitized(maxDurationMillis: Long? = null): ClipKeyframes {
        if (tracks.isEmpty()) return EMPTY
        val maxDur = maxDurationMillis?.coerceAtLeast(0L)
        val clean = LinkedHashMap<KeyframeProperty, List<KeyframePoint>>()
        for ((prop, rawPts) in tracks) {
            if (rawPts.isEmpty()) continue
            val sorted = rawPts
                .asSequence()
                .filter { it.value.isFinite() }
                .map { pt ->
                    val clampedTime = if (maxDur != null) {
                        pt.timeMillis.coerceIn(0L, maxDur)
                    } else {
                        pt.timeMillis.coerceAtLeast(0L)
                    }
                    KeyframePoint(
                        timeMillis = clampedTime,
                        value = prop.clamp(pt.value),
                        easing = pt.easing,
                    )
                }
                .sortedBy { it.timeMillis }
                .toList()
            val deduped = deduplicateSortedPoints(sorted)
            if (deduped.isNotEmpty()) {
                clean[prop] = deduped
            }
        }
        return if (clean.isEmpty()) EMPTY else ClipKeyframes(clean)
    }

    /**
     * 在 [splitOffsetMillis] 处拆分关键帧轨道，返回 `(左段关键帧, 右段关键帧)`。
     *
     * 为每一条已激活轨道在切口处补齐精确插值边界帧，且右段所有帧时刻减去 [splitOffsetMillis]。
     */
    fun splitAt(
        splitOffsetMillis: Long,
        totalDurationMillis: Long,
    ): Pair<ClipKeyframes, ClipKeyframes> {
        if (isEmpty) return EMPTY to EMPTY
        val safeTotal = totalDurationMillis.coerceAtLeast(0L)
        val cut = if (safeTotal > 0L) {
            splitOffsetMillis.coerceIn(0L, safeTotal)
        } else {
            splitOffsetMillis.coerceAtLeast(0L)
        }
        if (cut <= 0L) return EMPTY to sanitized()
        if (safeTotal > 0L && cut >= safeTotal) return sanitized() to EMPTY

        val leftTracks = LinkedHashMap<KeyframeProperty, List<KeyframePoint>>()
        val rightTracks = LinkedHashMap<KeyframeProperty, List<KeyframePoint>>()

        for ((prop, rawPts) in tracks) {
            val pts = deduplicateSortedPoints(ensureSortedPoints(rawPts))
            if (pts.isEmpty()) continue

            val boundaryValue = evaluate(prop, cut, prop.defaultValue)
            val exactAtCut = pts.firstOrNull { it.timeMillis == cut }
            val rightStartEasing = exactAtCut?.easing ?: easingActiveAt(pts, cut)

            val leftList = ArrayList<KeyframePoint>()
            for (pt in pts) {
                if (pt.timeMillis < cut) leftList += pt
            }
            leftList += exactAtCut ?: KeyframePoint(cut, boundaryValue, KeyframeEasing.LINEAR)
            leftTracks[prop] = deduplicateSortedPoints(leftList)

            val rightList = ArrayList<KeyframePoint>()
            rightList += KeyframePoint(0L, boundaryValue, rightStartEasing)
            for (pt in pts) {
                if (pt.timeMillis > cut) {
                    rightList += pt.copy(timeMillis = pt.timeMillis - cut)
                }
            }
            rightTracks[prop] = deduplicateSortedPoints(rightList)
        }
        return ClipKeyframes(leftTracks) to ClipKeyframes(rightTracks)
    }

    /**
     * 左右裁切重映射：截取原片段 `[trimStartOffsetMillis, trimStartOffsetMillis + newDurationMillis]`，
     * 重映射到 `[0, newDurationMillis]` 并在裁断处自动补齐首尾边界插值关键帧。
     */
    fun trimRange(
        trimStartOffsetMillis: Long,
        newDurationMillis: Long,
    ): ClipKeyframes {
        if (isEmpty || newDurationMillis <= 0L) return EMPTY
        val start = trimStartOffsetMillis.coerceAtLeast(0L)
        val end = start + newDurationMillis
        val result = LinkedHashMap<KeyframeProperty, List<KeyframePoint>>()

        for ((prop, rawPts) in tracks) {
            val pts = deduplicateSortedPoints(ensureSortedPoints(rawPts))
            if (pts.isEmpty()) continue

            val out = ArrayList<KeyframePoint>(pts.size + 2)
            val hasExactStart = pts.any { it.timeMillis == start }
            val hasExactEnd = pts.any { it.timeMillis == end }

            if (!hasExactStart && pts.first().timeMillis < start) {
                val startVal = evaluate(prop, start, prop.defaultValue)
                out += KeyframePoint(0L, startVal, easingActiveAt(pts, start))
            }
            for (pt in pts) {
                if (pt.timeMillis in start..end) {
                    out += pt.copy(timeMillis = pt.timeMillis - start)
                }
            }
            if (!hasExactEnd && pts.last().timeMillis > end) {
                val endVal = evaluate(prop, end, prop.defaultValue)
                out += KeyframePoint(newDurationMillis, endVal, KeyframeEasing.LINEAR)
            }
            val cleaned = deduplicateSortedPoints(out.sortedBy { it.timeMillis })
            if (cleaned.isNotEmpty()) {
                result[prop] = cleaned
            }
        }
        return if (result.isEmpty()) EMPTY else ClipKeyframes(result)
    }

    /** 变速导致片段总时长变化时，按比例重映射所有关键帧时刻。 */
    fun scaleDuration(
        oldDurationMillis: Long,
        newDurationMillis: Long,
    ): ClipKeyframes {
        if (isEmpty || oldDurationMillis <= 0L || newDurationMillis <= 0L || oldDurationMillis == newDurationMillis) {
            return this
        }
        val ratio = newDurationMillis.toDouble() / oldDurationMillis.toDouble()
        val scaled = LinkedHashMap<KeyframeProperty, List<KeyframePoint>>(tracks.size)
        for ((prop, rawPts) in tracks) {
            val pts = deduplicateSortedPoints(ensureSortedPoints(rawPts))
            if (pts.isEmpty()) continue
            val mapped = pts.map { pt ->
                val newTime = (pt.timeMillis.toDouble() * ratio).roundToLong().coerceIn(0L, newDurationMillis)
                pt.copy(timeMillis = newTime)
            }
            scaled[prop] = deduplicateSortedPoints(mapped.sortedBy { it.timeMillis })
        }
        return if (scaled.isEmpty()) EMPTY else ClipKeyframes(scaled)
    }

    companion object {
        private const val VOLUME_EPSILON = 0.001f
        val EMPTY = ClipKeyframes()

        private fun ensureSortedPoints(pts: List<KeyframePoint>): List<KeyframePoint> {
            if (pts.size <= 1) return pts
            var sorted = true
            for (i in 1 until pts.size) {
                if (pts[i].timeMillis < pts[i - 1].timeMillis) {
                    sorted = false
                    break
                }
            }
            return if (sorted) pts else pts.sortedBy { it.timeMillis }
        }

        private fun deduplicateSortedPoints(sorted: List<KeyframePoint>): List<KeyframePoint> {
            if (sorted.size <= 1) return sorted
            val out = ArrayList<KeyframePoint>(sorted.size)
            for (pt in sorted) {
                if (out.isNotEmpty() && out.last().timeMillis == pt.timeMillis) {
                    out[out.lastIndex] = pt
                } else {
                    out += pt
                }
            }
            return out
        }

        private fun easingActiveAt(sorted: List<KeyframePoint>, timeMillis: Long): KeyframeEasing {
            if (sorted.size < 2) return KeyframeEasing.LINEAR
            if (timeMillis <= sorted.first().timeMillis || timeMillis >= sorted.last().timeMillis) {
                return KeyframeEasing.LINEAR
            }
            for (i in 0 until sorted.lastIndex) {
                if (sorted[i].timeMillis <= timeMillis && timeMillis < sorted[i + 1].timeMillis) {
                    return sorted[i].easing
                }
            }
            return KeyframeEasing.LINEAR
        }
    }
}

/**
 * 关键帧实时预览求值与 FFmpeg 滤镜标量表达式编译器。
 */
object KeyframeFfmpegCompiler {

    /**
     * 将关键帧序列编译为 FFmpeg 标量数学表达式。
     *
     * 严格使用互不相交的半开区间分片：
     * `lt(t,t0)*v0 + gte(t,t0)*lt(t,t1)*(...) + ... + gte(t,tN)*vN`，
     * 杜绝 `between(t,t0,t1) + between(t,t1,t2)` 在接缝处叠加翻倍的经典坑，
     * 并完整代数展开 `LINEAR / EASE_IN / EASE_OUT / EASE_IN_OUT`。
     */
    fun buildScalarExpression(
        points: List<KeyframePoint>,
        fallback: Float,
        timeVar: String = "t",
    ): String {
        val safeVar = timeVar.trim().ifEmpty { "t" }
        val clean = points
            .asSequence()
            .filter { it.value.isFinite() }
            .map { it.copy(timeMillis = it.timeMillis.coerceAtLeast(0L)) }
            .sortedBy { it.timeMillis }
            .toList()
            .let { sorted ->
                if (sorted.size <= 1) sorted else buildList {
                    for (pt in sorted) {
                        if (isNotEmpty() && last().timeMillis == pt.timeMillis) {
                            this[lastIndex] = pt
                        } else {
                            add(pt)
                        }
                    }
                }
            }

        if (clean.isEmpty()) {
            return formatExprNumber(if (fallback.isFinite()) fallback.toDouble() else 0.0)
        }
        if (clean.size == 1) {
            return formatExprNumber(clean[0].value.toDouble())
        }

        val sb = StringBuilder(clean.size * 64)
        val firstT = formatExprNumber(clean.first().timeMillis / 1000.0)
        val firstV = formatExprNumber(clean.first().value.toDouble())
        sb.append("lt(").append(safeVar).append(',').append(firstT).append(")*(").append(firstV).append(')')

        for (i in 0 until clean.lastIndex) {
            val p0 = clean[i]
            val p1 = clean[i + 1]
            val t0Sec = p0.timeMillis / 1000.0
            val t1Sec = p1.timeMillis / 1000.0
            val dtSec = t1Sec - t0Sec
            if (dtSec <= 0.0) continue

            val t0Str = formatExprNumber(t0Sec)
            val t1Str = formatExprNumber(t1Sec)
            val v0 = p0.value.toDouble()
            val v1 = p1.value.toDouble()
            val dv = v1 - v0

            sb.append("+gte(").append(safeVar).append(',').append(t0Str)
                .append(")*lt(").append(safeVar).append(',').append(t1Str).append(")*")

            if (abs(dv) < 1e-7) {
                sb.append('(').append(formatExprNumber(v0)).append(')')
            } else {
                val u = "(($safeVar-$t0Str)/${formatExprNumber(dtSec)})"
                val easedExpr = when (p0.easing) {
                    KeyframeEasing.LINEAR -> u
                    KeyframeEasing.EASE_IN -> "($u*$u)"
                    KeyframeEasing.EASE_OUT -> "($u*(2-$u))"
                    KeyframeEasing.EASE_IN_OUT -> "($u*$u*(3-2*$u))"
                }
                sb.append('(')
                    .append(formatExprNumber(v0))
                    .append("+(")
                    .append(formatExprNumber(dv))
                    .append(")*")
                    .append(easedExpr)
                    .append(')')
            }
        }

        val lastT = formatExprNumber(clean.last().timeMillis / 1000.0)
        val lastV = formatExprNumber(clean.last().value.toDouble())
        sb.append("+gte(").append(safeVar).append(',').append(lastT).append(")*(").append(lastV).append(')')
        return sb.toString()
    }

    /** 实时预览一次性求值 5 项画面变换属性（位置 X/Y、缩放、旋转、不透明度）。 */
    fun buildEvaluateTransform(
        base: ClipTransformSettings,
        keyframes: ClipKeyframes,
        localTimeMillis: Long,
    ): ClipTransformSettings {
        if (keyframes.isEmpty) return base
        return base.copy(
            offsetX = keyframes.evaluate(KeyframeProperty.OFFSET_X, localTimeMillis, base.offsetX),
            offsetY = keyframes.evaluate(KeyframeProperty.OFFSET_Y, localTimeMillis, base.offsetY),
            scale = keyframes.evaluate(KeyframeProperty.SCALE, localTimeMillis, base.scale),
            rotationDeg = keyframes.evaluate(KeyframeProperty.ROTATION, localTimeMillis, base.rotationDeg),
            opacity = keyframes.evaluate(KeyframeProperty.OPACITY, localTimeMillis, base.opacity),
        )
    }

    private fun formatExprNumber(value: Double): String {
        if (!value.isFinite() || abs(value) < 1e-9) return "0"
        val raw = String.format(Locale.US, "%.6f", value).trimEnd('0').trimEnd('.')
        return if (raw.isEmpty() || raw == "-0") "0" else raw
    }
}

fun encodeKeyframes(kf: ClipKeyframes): JSONObject? {
    val clean = kf.sanitized()
    if (clean.isEmpty) return null
    val root = JSONObject()
    for ((prop, pts) in clean.tracks) {
        if (pts.isEmpty()) continue
        val arr = JSONArray()
        for (pt in pts) {
            val item = JSONObject()
                .put("timeMillis", pt.timeMillis)
                .put("value", pt.value.toDouble())
            if (pt.easing != KeyframeEasing.LINEAR) {
                item.put("easing", pt.easing.key)
            }
            arr.put(item)
        }
        root.put(prop.key, arr)
    }
    return if (root.length() == 0) null else root
}

fun decodeKeyframes(obj: JSONObject?): ClipKeyframes {
    if (obj == null || obj.length() == 0) return ClipKeyframes.EMPTY
    val map = LinkedHashMap<KeyframeProperty, List<KeyframePoint>>()
    for (prop in KeyframeProperty.entries) {
        val arr = obj.optJSONArray(prop.key) ?: continue
        val pts = ArrayList<KeyframePoint>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            if (!item.has("timeMillis") || !item.has("value")) continue
            val t = item.optLong("timeMillis", -1L)
            if (t < 0L) continue
            val v = item.optDouble("value", Double.NaN).toFloat()
            if (!v.isFinite()) continue
            val easing = KeyframeEasing.fromKey(item.optString("easing", null))
            pts += KeyframePoint(timeMillis = t, value = prop.clamp(v), easing = easing)
        }
        if (pts.isNotEmpty()) {
            map[prop] = pts
        }
    }
    return ClipKeyframes(map).sanitized()
}
