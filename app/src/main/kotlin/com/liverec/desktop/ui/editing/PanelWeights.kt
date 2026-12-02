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
 * 高度足够分栏时，限制上半工作台占比，给时间线留出 [minTimelinePx]。
 * 装不下时由布局切为定高滚动面板；这里仍返回合法权重，不把 0 当作布局模式。
 */
fun clampStageFraction(
    fraction: Float,
    containerHeightPx: Float,
    minTimelinePx: Float,
): Float {
    val lower = 0.28f
    if (containerHeightPx <= minTimelinePx || minTimelinePx <= 0f) return fraction.coerceIn(lower, 0.78f)
    val ceiling = ((containerHeightPx - minTimelinePx) / containerHeightPx).coerceAtMost(0.78f)
    // 容器矮到连设计下限都装不下时，优先保住时间线，不再守 0.28
    if (ceiling < lower) return ceiling
    return fraction.coerceIn(lower, ceiling)
}

/**
 * 底部通栏时间线所需的最小高度（dp）。
 *
 * - 无弹幕密度条：外边距(6) + 容器上下内边距(10) + 工具条(32) + 间距(4) + 标尺(24) + 主轨(76) + 水平滚动条(10) = 162dp
 * - 有弹幕密度条：额外叠加弹幕密度条(30dp) + 与主轨间距(4dp) = 196dp
 */
fun minTimelineHeightDp(hasDanmaku: Boolean): Float = if (hasDanmaku) 196f else 162f

/**
 * 依据当前窗口净高计算上半工作台的默认初始比例：
 * 既让预览区在常规桌面窗口下保持充足画面，又在较矮窗口（例如 980x640 或 125%/150% DPI）
 * 下自动给足底部时间线与左右栏，不发生底部按钮或最后一行内容截断。
 */
fun defaultStageFraction(
    containerHeightPx: Float,
    minTimelinePx: Float,
    preferredFraction: Float = 0.60f,
): Float = clampStageFraction(
    fraction = preferredFraction,
    containerHeightPx = containerHeightPx,
    minTimelinePx = minTimelinePx,
)

/** 保持三栏总和为 1f 并各自满足当前窗口下的最小安全权重。 */
fun clampThreeColumnWeights(
    material: Float,
    preview: Float,
    inspector: Float,
    minMaterial: Float,
    minPreview: Float,
    minInspector: Float,
): Triple<Float, Float, Float> {
    val totalMin = minMaterial + minPreview + minInspector
    if (totalMin >= 1f) {
        return Triple(minMaterial / totalMin, minPreview / totalMin, minInspector / totalMin)
    }
    var m = material.coerceAtLeast(minMaterial)
    var i = inspector.coerceAtLeast(minInspector)
    var p = (1f - m - i)
    if (p < minPreview) {
        var deficit = minPreview - p
        p = minPreview
        val mSlack = (m - minMaterial).coerceAtLeast(0f)
        val takeM = minOf(mSlack, deficit / 2f)
        m -= takeM
        deficit -= takeM
        val iSlack = (i - minInspector).coerceAtLeast(0f)
        val takeI = minOf(iSlack, deficit)
        i -= takeI
        deficit -= takeI
        if (deficit > 0f) {
            val extraM = minOf((m - minMaterial).coerceAtLeast(0f), deficit)
            m -= extraM
        }
    }
    val sum = (m + p + i).coerceAtLeast(0.001f)
    return Triple(m / sum, p / sum, i / sum)
}
