package com.liverec.desktop.ui.editing

/**
 * 工作台面板权重的纯函数。
 *
 * 分隔条拖动时，相邻两栏此消彼长：一栏多占多少，另一栏就少占多少。
 * 两栏各自夹在自己的区间里，被夹住时只能按**实际让出的量**回填 ——
 * 否则一栏撞墙、另一栏还在按愿望值走，两栏之和就不再是原来的那个数。
 */
fun shiftWeights(
    left: Float,
    right: Float,
    delta: Float,
    leftRange: ClosedFloatingPointRange<Float>,
    rightRange: ClosedFloatingPointRange<Float>,
): Pair<Float, Float> {
    val newLeft = (left + delta).coerceIn(leftRange)
    val actualDelta = newLeft - left
    val newRight = (right - actualDelta).coerceIn(rightRange)
    val rightDelta = right - newRight
    return Pair(left + rightDelta, newRight)
}

/**
 * 把上半工作台占比 [fraction] 夹进合法区间，同时保证底部时间线不少于 [minTimelinePx]。
 *
 * 时间线自身有固定高度（工具条 + 标尺 + 轨道），窗口变矮时如果仍按 0.78 分配，
 * 它会被压成一条细线。所以上限要跟着容器高度走。
 * 容器高度还没量出来（<=0）时不动，只夹原区间。
 */
fun clampStageFraction(
    fraction: Float,
    containerHeightPx: Float,
    minTimelinePx: Float,
): Float {
    val lower = 0.28f
    if (containerHeightPx <= 0f || minTimelinePx <= 0f) return fraction.coerceIn(lower, 0.78f)
    val ceiling = (1f - minTimelinePx / containerHeightPx).coerceIn(0f, 0.78f)
    // 容器矮到连设计下限都装不下时，优先保住时间线，不再守 0.28
    if (ceiling < lower) return ceiling
    return fraction.coerceIn(lower, ceiling)
}
