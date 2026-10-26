package com.liverec.desktop.ui.player

/**
 * 把「一段一段的时间」铺成一条线上的方块，再把手指/指针的落点换算回时间。
 * 纯算术层，与移动端 E:\AI\record\app\src\main\java\com\liverec\ui\TimelineGeometry.kt 100% 对齐。
 */

/** 时间线上的一个区间，单位毫秒。 */
data class TimelineSpan(val startMillis: Long, val endMillis: Long)

/**
 * 画出来的一块。
 * [leftPx]/[rightPx] 已经夹进 `0..width`，[startMillis]/[endMillis] 也同步夹过。
 */
data class TimelineSpanRect(
    /** 它在原始列表里的下标。 */
    val index: Int,
    val leftPx: Float,
    val rightPx: Float,
    val startMillis: Long,
    val endMillis: Long,
) {
    val widthPx: Float get() = rightPx - leftPx
}

/**
 * 把 [spans] 按时间比例铺到 [widthPx] 宽的时间线上。
 */
fun layoutTimeline(
    spans: List<TimelineSpan>,
    totalMillis: Long,
    widthPx: Float,
): List<TimelineSpanRect> {
    if (spans.isEmpty() || totalMillis <= 0L || widthPx <= 0f) return emptyList()
    return spans.mapIndexed { index, span ->
        val start = span.startMillis.coerceIn(0L, totalMillis)
        val end = span.endMillis.coerceIn(start, totalMillis)
        TimelineSpanRect(
            index = index,
            leftPx = xOfTime(start, totalMillis, widthPx),
            rightPx = xOfTime(end, totalMillis, widthPx),
            startMillis = start,
            endMillis = end,
        )
    }
}

/**
 * 鼠标/手指落在 [xPx] 处，是时间轴上的哪一刻。
 */
fun timeAtX(xPx: Float, totalMillis: Long, widthPx: Float): Long {
    if (totalMillis <= 0L || widthPx <= 0f) return 0L
    val ratio = (xPx / widthPx).coerceIn(0f, 1f)
    return (totalMillis * ratio.toDouble()).toLong().coerceIn(0L, totalMillis)
}

/** [timeAtX] 的反函数：某一刻画在哪个像素上。 */
fun xOfTime(millis: Long, totalMillis: Long, widthPx: Float): Float {
    if (totalMillis <= 0L || widthPx <= 0f) return 0f
    val ratio = (millis.toDouble() / totalMillis).coerceIn(0.0, 1.0)
    return (ratio * widthPx).toFloat()
}

/**
 * 某一刻落在第几段，没有就 `null`。
 * 交界处算后面那一段。
 */
fun spanIndexAtTime(spans: List<TimelineSpan>, millis: Long): Int? {
    if (spans.isEmpty() || millis < 0L) return null
    for ((index, span) in spans.withIndex()) {
        if (millis in span.startMillis until span.endMillis) return index
    }
    // 恰好落在最后一段的终点
    val last = spans.lastOrNull()
    if (last != null && millis == last.endMillis) return spans.lastIndex
    return null
}
