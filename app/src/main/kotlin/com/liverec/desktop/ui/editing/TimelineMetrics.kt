package com.liverec.desktop.ui.editing

import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * 时间线的像素数学：缩放映射、刻度步长、毫秒与像素互转、磁吸。
 *
 * 全是纯函数，因为这里算错时界面**不会报错** —— 只能靠截图看出「块没对齐标尺」
 * 或者「点 8 秒却定位到 7.3 秒」。放在 JVM 上钉死边界成本最低。
 */
object TimelineMetrics {
    const val MIN_PX_PER_SECOND = 4f
    const val MAX_PX_PER_SECOND = 160f
    const val DEFAULT_PX_PER_SECOND = 24f

    /** 磁吸阈值（像素）。换算成毫秒后与相邻片段边界比对。 */
    const val SNAP_THRESHOLD_PX = 6f

    /**
     * 片段块的最小**命中**宽度（dp，不参与等比缩放）。
     *
     * 0.5 秒的段在 4px/s 下只有 2px 宽，按视觉宽度做点击判定基本点不中；
     * 命中区单独放宽，视觉上仍是等比的一根细条。
     */
    const val MIN_HIT_WIDTH_DP = 14f

    private const val RATIO = MAX_PX_PER_SECOND / MIN_PX_PER_SECOND
    private val STEP_CANDIDATES = intArrayOf(1, 2, 5, 10, 30, 60)

    /** 刻度之间最少留多少像素，少于它标签就挤成一团。 */
    private const val MIN_LABEL_SPACING_PX = 60f

    /** 滑块位置（0..1）→ 像素每秒。对数映射，两端手感一致。 */
    fun pxPerSecondForZoom(zoom: Float): Float =
        MIN_PX_PER_SECOND * RATIO.toDouble().pow(zoom.coerceIn(0f, 1f).toDouble()).toFloat()

    /** 像素每秒 → 滑块位置（0..1）。 */
    fun zoomForPxPerSecond(pxPerSecond: Float): Float {
        val clamped = pxPerSecond.coerceIn(MIN_PX_PER_SECOND, MAX_PX_PER_SECOND)
        return (ln(clamped / MIN_PX_PER_SECOND) / ln(RATIO)).toFloat().coerceIn(0f, 1f)
    }

    /** 「适配」：把 [totalMillis] 铺满 [viewportPx]。空项目回默认值。 */
    fun fitPxPerSecond(totalMillis: Long, viewportPx: Float): Float {
        if (totalMillis <= 0L || viewportPx <= 0f) return DEFAULT_PX_PER_SECOND
        val px = viewportPx / (totalMillis / 1000f)
        return px.coerceIn(MIN_PX_PER_SECOND, MAX_PX_PER_SECOND)
    }

    /** 标尺主刻度间隔（秒）：选第一个让标签间距 ≥ [MIN_LABEL_SPACING_PX] 的档位。 */
    fun rulerStepSeconds(pxPerSecond: Float): Int =
        STEP_CANDIDATES.firstOrNull { it * pxPerSecond >= MIN_LABEL_SPACING_PX } ?: STEP_CANDIDATES.last()

    fun xForTime(timeMs: Long, pxPerSecond: Float): Float =
        (timeMs.coerceAtLeast(0L) / 1000f) * pxPerSecond

    fun timeForX(xPx: Float, pxPerSecond: Float): Long =
        if (pxPerSecond <= 0f) 0L
        else (xPx.coerceAtLeast(0f) / pxPerSecond * 1000f).roundToLong()

    /**
     * 磁吸：[timeMs] 与 [candidates] 中某个边界在像素上足够近时贴上去。
     *
     * 阈值按像素给而不是按毫秒，因为「多近才算近」取决于当前缩放 ——
     * 放大后 250ms 隔得很远，缩小后几乎重合。
     */
    fun snapTime(
        timeMs: Long,
        candidates: List<Long>,
        pxPerSecond: Float,
        thresholdPx: Float = SNAP_THRESHOLD_PX,
    ): Long {
        var best: Long? = null
        var bestDistance = Float.MAX_VALUE
        for (candidate in candidates) {
            val distance = kotlin.math.abs(xForTime(candidate, pxPerSecond) - xForTime(timeMs, pxPerSecond))
            if (distance <= thresholdPx && distance < bestDistance) {
                best = candidate
                bestDistance = distance
            }
        }
        return (best ?: timeMs).coerceAtLeast(0L)
    }

    /** 标尺与时间码共用的 `mm:ss`。分钟允许超过两位（长成片会到 90 分钟以上）。 */
    fun formatRulerLabel(timeMs: Long): String {
        val totalSeconds = (timeMs.coerceAtLeast(0L) / 1000L)
        return "%02d:%02d".format(totalSeconds / 60, totalSeconds % 60)
    }
}
