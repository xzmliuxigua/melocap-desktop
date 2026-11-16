package com.liverec.desktop.danmaku

/**
 * 弹幕轨道分配：决定每条弹幕占哪一行。
 *
 * ## 为什么单独抽出来
 *
 * 播放器里的叠加预览、导出的 ASS 字幕、烧进画面的硬压制三处必须用同一套规则。
 * 各写一份的话，同一条弹幕在预览里落在第 3 轨、在导出的字幕里落在第 5 轨。
 *
 * ## 为什么按时间顺序贪心
 *
 * 每条弹幕挑第一条有空位的轨道。「有空位」= 上一条已经走到「自身宽度 + 间隙」都进了画面。
 * 轨道全满时后来的直接丢弃（记 [NO_LANE]）。
 */
object DanmakuLayout {

    /** 一条弹幕从右边走到完全离开左边所需的毫秒数。 */
    const val TRAVEL_MILLIS = 8_000L

    /** 轨道号 -1：轨道全满，这条不显示。 */
    const val NO_LANE = -1

    /** 轨道间距相对字号 */
    const val LANE_SPACING = 1.45f

    /** 两条弹幕之间至少留的空隙，单位是字号 */
    const val GAP_EM = 2f

    /** 轨道数上限 */
    const val MAX_LANES = 20

    /** 弹幕只占画面上方这么多比例 */
    const val LANE_AREA_RATIO = 0.8f

    /** 描边宽度，单位是字号 */
    const val OUTLINE_SPACING = 0.10f

    private const val MIN_HOLD_MILLIS = 300L

    /**
     * @param times 每条弹幕的时间偏移，必须升序
     * @param widths 与 [times] 一一对应的文本宽度
     * @param laneCount 可用轨道数
     * @param viewWidthPx 画面宽度
     * @param gapPx 两条弹幕之间至少留出的空隙
     * @return 与 [times] 等长的轨道号数组，[NO_LANE] 表示被丢弃
     */
    fun assignLanes(
        times: LongArray,
        widths: FloatArray,
        laneCount: Int,
        viewWidthPx: Float,
        gapPx: Float,
        travelMillis: Long = TRAVEL_MILLIS,
    ): IntArray {
        val lanes = IntArray(times.size) { NO_LANE }
        if (laneCount <= 0 || viewWidthPx <= 0f || travelMillis <= 0L) return lanes

        val lastAt = LongArray(laneCount) { Long.MIN_VALUE }
        val lastWidth = FloatArray(laneCount)
        val clearGap = gapPx.coerceIn(0f, viewWidthPx).toDouble()

        for (i in times.indices) {
            val at = times[i]
            val width = widths[i].coerceAtLeast(0f)
            val lane = (0 until laneCount).firstOrNull { laneIdx ->
                canFollow(
                    prevAt = lastAt[laneIdx],
                    prevWidth = lastWidth[laneIdx],
                    curAt = at,
                    curWidth = width,
                    viewWidthPx = viewWidthPx.toDouble(),
                    clearGap = clearGap,
                    travelMillis = travelMillis.toDouble(),
                )
            } ?: continue

            lanes[i] = lane
            lastAt[lane] = at
            lastWidth[lane] = width
        }
        return lanes
    }

    private fun canFollow(
        prevAt: Long,
        prevWidth: Float,
        curAt: Long,
        curWidth: Float,
        viewWidthPx: Double,
        clearGap: Double,
        travelMillis: Double,
    ): Boolean {
        if (prevAt == Long.MIN_VALUE) return true
        val dt = curAt - prevAt
        if (dt < MIN_HOLD_MILLIS) return false
        if (dt >= travelMillis) return true

        val prevProgressAtEnter = dt.toDouble() / travelMillis
        val prevTailAtEnter = (viewWidthPx + prevWidth) * (1.0 - prevProgressAtEnter)
        if (viewWidthPx - prevTailAtEnter < clearGap - 1e-3) return false

        // 宽度越大的弹幕跑得越快：必须同时检查前一条完全离开左边时，后一条仍未追撞上去。
        val curElapsedAtPrevExit = travelMillis - dt.toDouble()
        val curHeadAtPrevExit = viewWidthPx - (viewWidthPx + curWidth) * (curElapsedAtPrevExit / travelMillis)
        return curHeadAtPrevExit >= clearGap - 1e-3
    }

    /** 按画面高度定字号：1080 得 33、720 得 22 */
    fun fontSizeFor(frameHeightPx: Int): Int = (frameHeightPx / 32).coerceIn(12, 64)

    /** 按画面高度能放下几条轨道 */
    fun laneCountFor(frameHeightPx: Float, laneHeightPx: Float): Int {
        if (laneHeightPx <= 0f) return 1
        return ((frameHeightPx * LANE_AREA_RATIO) / laneHeightPx).toInt().coerceIn(1, MAX_LANES)
    }
}
