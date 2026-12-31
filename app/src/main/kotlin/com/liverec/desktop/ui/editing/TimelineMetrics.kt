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
    const val BASE_MIN_PX_PER_SECOND = 4f
    const val ABSOLUTE_MIN_PX_PER_SECOND = 1e-4f
    internal const val FIT_RIGHT_MARGIN_DP = 12f
    private const val FIT_TOLERANCE_PX = 1f
    const val MIN_PX_PER_SECOND = 0.04f
    const val MAX_PX_PER_SECOND = 160f
    const val DEFAULT_PX_PER_SECOND = 24f

    /** 播放头吸附阈值（像素）。换算成毫秒后与片段边界比对；6px 太紧，手感感觉不到。 */
    const val SNAP_THRESHOLD_PX = 12f

    /**
     * 片段块的最小**命中**宽度（dp，不参与等比缩放）。
     *
     * 0.5 秒的段在低缩放下可能只有不到 2px 宽，按视觉宽度做点击判定基本点不中；
     * 命中区单独放宽，视觉上仍是等比的一根细条。
     */
    const val MIN_HIT_WIDTH_DP = 14f

    private val STEP_CANDIDATES = intArrayOf(
        1, 2, 5, 10, 15, 30,
        60, 120, 300, 600, 900, 1800, 3600,
        7200, 10_800, 21_600, 43_200, 86_400,
    )

    /** 刻度之间最少留多少像素，少于它标签就挤成一团。 */
    private const val MIN_LABEL_SPACING_PX = 68f

    internal fun usableViewportPx(viewportPx: Float, rightMarginPx: Float): Float =
        if (viewportPx > rightMarginPx) viewportPx - rightMarginPx else viewportPx.coerceAtLeast(0f)

    internal fun exceedsFitWidth(mediaWidthPx: Float, usableViewportPx: Float): Boolean =
        mediaWidthPx - usableViewportPx > FIT_TOLERANCE_PX

    /** 仅真正超出适配宽度时加尾白；缩放再换算回像素可能比原宽多一个 Float ULP。 */
    internal fun scrollContentWidthPx(
        mediaWidthPx: Float,
        viewportWidthPx: Float,
        usableViewportPx: Float,
        tailPaddingPx: Float,
    ): Float = if (viewportWidthPx > 0f && exceedsFitWidth(mediaWidthPx, usableViewportPx)) {
        maxOf(viewportWidthPx, mediaWidthPx + tailPaddingPx)
    } else {
        viewportWidthPx.coerceAtLeast(0f)
    }

    /** 计算当前项目时长与视口宽度下的动态最小缩放下限（既可一屏概览全片，又不高于 4 px/s 基线）。 */
    fun effectiveMinPxPerSecond(totalMillis: Long = 0L, viewportPx: Float = 0f): Float {
        if (totalMillis <= 0L || viewportPx <= 0f) return MIN_PX_PER_SECOND
        return minOf(BASE_MIN_PX_PER_SECOND, fitPxPerSecond(totalMillis, viewportPx))
    }

    /** 滑块位置（0..1）→ 像素每秒。对数映射，支持动态最小下限以适配任意长视频一屏概览。 */
    fun pxPerSecondForZoom(zoom: Float, minPxPerSecond: Float = MIN_PX_PER_SECOND): Float {
        val safeMin = minPxPerSecond.coerceIn(ABSOLUTE_MIN_PX_PER_SECOND, MAX_PX_PER_SECOND * 0.99f)
        val ratio = (MAX_PX_PER_SECOND / safeMin).toDouble()
        return safeMin * ratio.pow(zoom.coerceIn(0f, 1f).toDouble()).toFloat()
    }

    /** 像素每秒 → 滑块位置（0..1）。 */
    fun zoomForPxPerSecond(pxPerSecond: Float, minPxPerSecond: Float = MIN_PX_PER_SECOND): Float {
        val safeMin = minPxPerSecond.coerceIn(ABSOLUTE_MIN_PX_PER_SECOND, MAX_PX_PER_SECOND * 0.99f)
        val clamped = pxPerSecond.coerceIn(safeMin, MAX_PX_PER_SECOND)
        val ratio = MAX_PX_PER_SECOND / safeMin
        return (ln(clamped / safeMin) / ln(ratio)).toFloat().coerceIn(0f, 1f)
    }

    /** 按恒定倍率（如 `1.18f` / `1f / 1.18f`）缩放当前时间轴比例，保持长短视频滚轮缩放手感一致。 */
    fun stepZoomPxPerSecond(
        currentPxPerSecond: Float,
        factor: Float,
        minPxPerSecond: Float = MIN_PX_PER_SECOND,
    ): Float {
        val safeMin = minPxPerSecond.coerceIn(ABSOLUTE_MIN_PX_PER_SECOND, MAX_PX_PER_SECOND * 0.99f)
        if (!currentPxPerSecond.isFinite() || currentPxPerSecond <= 0f) {
            return DEFAULT_PX_PER_SECOND.coerceIn(safeMin, MAX_PX_PER_SECOND)
        }
        if (!factor.isFinite() || factor <= 0f) {
            return currentPxPerSecond.coerceIn(safeMin, MAX_PX_PER_SECOND)
        }
        return (currentPxPerSecond * factor).coerceIn(safeMin, MAX_PX_PER_SECOND)
    }

    /** 「适配」：把 [totalMillis] 完整装进 [viewportPx]。空项目回默认值。 */
    fun fitPxPerSecond(totalMillis: Long, viewportPx: Float): Float {
        if (totalMillis <= 0L || viewportPx <= 0f) return DEFAULT_PX_PER_SECOND
        val px = (viewportPx.toDouble() / (totalMillis.toDouble() / 1000.0)).toFloat()
        return px.coerceIn(ABSOLUTE_MIN_PX_PER_SECOND, MAX_PX_PER_SECOND)
    }

    /** 主刻度使用整秒、整分、整时、整天的间隔；超过一天后继续倍增，直到标签放得下。 */
    fun rulerStepSeconds(pxPerSecond: Float, minSpacingPx: Float = MIN_LABEL_SPACING_PX): Int {
        if (!pxPerSecond.isFinite() || pxPerSecond <= 0f) return STEP_CANDIDATES.last()
        STEP_CANDIDATES.firstOrNull { it * pxPerSecond >= minSpacingPx }?.let { return it }
        var step = STEP_CANDIDATES.last()
        while (step * pxPerSecond < minSpacingPx) {
            if (step > Int.MAX_VALUE / 2) return Int.MAX_VALUE
            step *= 2
        }
        return step
    }

    /**
     * 主刻度内的副刻度等分数（参考剪映：高倍率缩放时展示 0.2s/0.5s 亚秒细刻度，常规倍率 2/4/5 等分）。
     */
    fun rulerSubdivisions(pxPerSecond: Float, stepSeconds: Int): Int {
        if (!pxPerSecond.isFinite() || pxPerSecond <= 0f || stepSeconds <= 0) return 2
        val majorSpacingPx = stepSeconds * pxPerSecond
        return when {
            stepSeconds == 1 && pxPerSecond >= 110f -> 10
            stepSeconds == 1 && pxPerSecond >= 55f -> 5
            stepSeconds == 1 && pxPerSecond >= 24f -> 2
            stepSeconds == 2 && majorSpacingPx >= 90f -> 4
            stepSeconds == 5 && majorSpacingPx >= 90f -> 5
            stepSeconds == 10 && majorSpacingPx >= 80f -> 5
            stepSeconds == 15 && majorSpacingPx >= 75f -> 3
            stepSeconds == 30 && majorSpacingPx >= 80f -> 6
            stepSeconds >= 60 && majorSpacingPx >= 80f -> 4
            else -> 2
        }
    }

    /** 播放头悬浮胶囊与鼠标预览气泡使用的精确时间码（`MM:SS.d` 或 `H:MM:SS.d`）。 */
    fun formatPreciseTimecode(timeMs: Long): String {
        val safe = timeMs.coerceAtLeast(0L)
        val totalTenths = (safe + 50L) / 100L
        val tenths = totalTenths % 10L
        val totalSeconds = totalTenths / 10L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(java.util.Locale.ROOT, "%d:%02d:%02d.%d", hours, minutes, seconds, tenths)
        } else {
            String.format(java.util.Locale.ROOT, "%02d:%02d.%d", minutes, seconds, tenths)
        }
    }

    /** 极小倍率保留四位小数，不把长录播全览显示成 0.00 px/s。 */
    fun formatZoomScale(pxPerSecond: Float): String {
        val safe = pxPerSecond.coerceAtLeast(0f)
        return when {
            safe >= 9.95f -> "${kotlin.math.round(safe).toInt()} px/s"
            safe >= 0.995f -> String.format(java.util.Locale.ROOT, "%.1f px/s", safe)
            safe >= 0.1f -> String.format(java.util.Locale.ROOT, "%.2f px/s", safe)
            else -> String.format(java.util.Locale.ROOT, "%.4f px/s", safe)
        }
    }

    fun xForTime(timeMs: Long, pxPerSecond: Float): Float =
        ((timeMs.coerceAtLeast(0L).toDouble() / 1000.0) * pxPerSecond.toDouble()).toFloat()

    fun timeForX(xPx: Float, pxPerSecond: Float): Long =
        if (pxPerSecond <= 0f) 0L
        else ((xPx.coerceAtLeast(0f).toDouble() / pxPerSecond.toDouble()) * 1000.0).roundToLong()

    /**
     * 夹紧标尺/空轨/播放头拖拽时的内容 X 坐标，防止拖过媒体结尾进入尾随空白区导致回拉卡顿。
     */
    fun clampPlayheadContentX(contentX: Float, mediaWidthPx: Float): Float =
        if (mediaWidthPx > 0f) contentX.coerceIn(0f, mediaWidthPx) else 0f

    /** 磁吸标签专用精简时间码 `MM:SS.d`（十分之一秒精度）。 */
    fun formatSnapGuideTime(timeMs: Long): String {
        val totalTenths = ((timeMs.coerceAtLeast(0L) + 50L) / 100L)
        val tenths = totalTenths % 10L
        val totalSeconds = totalTenths / 10L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return String.format(java.util.Locale.ROOT, "%02d:%02d.%d", minutes, seconds, tenths)
    }

    /** 把窗口坐标下的指针 X 转换成考虑轨道左侧偏移和横向滚动后的时间轴毫秒数。 */
    fun dropTimeForPointer(
        pointerX: Float,
        trackLeftPx: Float,
        scrollPx: Float,
        pxPerSecond: Float,
    ): Long = timeForX((pointerX - trackLeftPx + scrollPx).coerceAtLeast(0f), pxPerSecond)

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
    ): Long = snapTimeDetailed(timeMs, candidates, pxPerSecond, thresholdPx).millis

    /** 返回吸附后时刻及是否真的发生磁吸（供 UI 绘制吸附参考竖线）。 */
    fun snapTimeDetailed(
        timeMs: Long,
        candidates: List<Long>,
        pxPerSecond: Float,
        thresholdPx: Float = SNAP_THRESHOLD_PX,
    ): SnapResult {
        if (pxPerSecond <= 0f) return SnapResult(timeMs.coerceAtLeast(0L), snapped = false)
        var best: Long? = null
        var bestDistance = Float.MAX_VALUE
        val targetX = xForTime(timeMs, pxPerSecond)
        for (candidate in candidates) {
            val distance = kotlin.math.abs(xForTime(candidate, pxPerSecond) - targetX)
            if (distance <= thresholdPx && distance < bestDistance) {
                best = candidate
                bestDistance = distance
            }
        }
        return if (best != null) {
            SnapResult(best.coerceAtLeast(0L), snapped = true)
        } else {
            SnapResult(timeMs.coerceAtLeast(0L), snapped = false)
        }
    }

    /**
     * 按累计毫秒直接换算每段起止像素，彻底消除每段累加 `gapPx`/`insetPx` 导致的时间轴漂移。
     *
     * 视觉缝隙仅通过单个片段块绘制内缩实现，不改变后续片段的起止时间坐标。
     */
    fun layoutSegmentSpans(durationsMs: List<Long>, pxPerSecond: Float): List<SegmentSpanPx> {
        if (durationsMs.isEmpty()) return emptyList()
        val result = ArrayList<SegmentSpanPx>(durationsMs.size)
        var cursorMs = 0L
        for (duration in durationsMs) {
            val safeDuration = duration.coerceAtLeast(0L)
            val startMs = cursorMs
            val endMs = startMs + safeDuration
            cursorMs = endMs
            val left = xForTime(startMs, pxPerSecond)
            val right = xForTime(endMs, pxPerSecond)
            result.add(SegmentSpanPx(leftPx = left, widthPx = (right - left).coerceAtLeast(0f)))
        }
        return result
    }

    /**
     * 计算与视口 `[viewportStartPx - overscanPx, viewportStartPx + viewportWidthPx + overscanPx]`
     * 相交的片段下标区间（二分查找，O(log N)）。
     */
    fun visibleSegmentIndices(
        spans: List<SegmentSpanPx>,
        viewportStartPx: Float,
        viewportWidthPx: Float,
        overscanPx: Float = 120f,
    ): IntRange {
        if (spans.isEmpty() || viewportWidthPx <= 0f) return IntRange.EMPTY
        val minX = viewportStartPx - overscanPx
        val maxX = viewportStartPx + viewportWidthPx + overscanPx

        // 找第一个 rightPx >= minX 的段
        var lo = 0
        var hi = spans.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (spans[mid].rightPx < minX) lo = mid + 1 else hi = mid
        }
        val first = lo
        if (first >= spans.size || spans[first].leftPx > maxX) return IntRange.EMPTY

        // 找最后一个 leftPx <= maxX 的段
        lo = first
        hi = spans.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (spans[mid].leftPx <= maxX) lo = mid + 1 else hi = mid
        }
        val last = (lo - 1).coerceAtLeast(first)
        return first..last
    }

    /** 返回视口本地坐标的交集；完全在屏外的区间收为最近边缘处的零宽区间。 */
    internal fun viewportSlice(
        contentLeftPx: Float,
        contentWidthPx: Float,
        viewportStartPx: Float,
        viewportWidthPx: Float,
    ): SegmentSpanPx {
        val width = viewportWidthPx.coerceAtLeast(0f)
        val localLeft = contentLeftPx - viewportStartPx
        val left = localLeft.coerceIn(0f, width)
        val right = (localLeft + contentWidthPx).coerceIn(left, width)
        return SegmentSpanPx(left, right - left)
    }

    /** overscan 只用于 [visibleSegmentIndices]；胶片相位从原片段的绘制起点计，不从视口计。 */
    fun clipBlockVisualSlice(
        contentLeftPx: Float,
        contentWidthPx: Float,
        gapPx: Float,
        viewportStartPx: Float,
        viewportWidthPx: Float,
    ): VisibleBlockSlice? {
        val inset = if (contentWidthPx > gapPx + 2f) gapPx / 2f else 0f
        val blockLeft = contentLeftPx + inset
        val blockWidth = (contentWidthPx - 2f * inset).coerceAtLeast(2f)
        val slice = viewportSlice(blockLeft, blockWidth, viewportStartPx, viewportWidthPx)
        if (slice.widthPx <= 0f) return null
        val localLeft = blockLeft - viewportStartPx
        return VisibleBlockSlice(
            screenLeftPx = slice.leftPx,
            clippedWidthPx = slice.widthPx,
            tilePhasePx = slice.leftPx - localLeft,
            showsLeftEdge = localLeft >= 0f,
            showsRightEdge = localLeft + blockWidth <= viewportWidthPx,
        )
    }

    /**
     * 缩放锚点计算：保持视口内 [anchorViewportX] 所指时间点在缩放前后屏幕位置不变。
     */
    fun anchoredScrollPx(
        currentScrollPx: Float,
        anchorViewportX: Float,
        oldPxPerSecond: Float,
        newPxPerSecond: Float,
        contentWidthPx: Float,
        viewportWidthPx: Float,
    ): Float {
        if (oldPxPerSecond <= 0f || newPxPerSecond <= 0f || viewportWidthPx <= 0f) return 0f
        val maxScroll = (contentWidthPx - viewportWidthPx).coerceAtLeast(0f)
        if (maxScroll <= 0f) return 0f
        val clampedAnchor = anchorViewportX.coerceIn(0f, viewportWidthPx)
        val anchorSeconds = ((currentScrollPx.toDouble() + clampedAnchor.toDouble()) / oldPxPerSecond.toDouble())
            .coerceAtLeast(0.0)
        val newContentX = anchorSeconds * newPxPerSecond.toDouble()
        return (newContentX - clampedAnchor.toDouble()).toFloat().coerceIn(0f, maxScroll)
    }

    /**
     * 外部快捷键/适配触发缩放变更时的锚定计算。
     *
     * 必须使用旧缩放 [oldPxPerSecond] 对应的 `oldMaxScroll` 夹断 [rawScrollPx]，绝不能使用新缩放
     * 下已缩小的 `maxScroll` 夹断后再回代旧缩放计算锚点，否则缩小时会把视口末尾的播放头甩出屏幕右侧。
     */
    fun externalZoomScrollPx(
        rawScrollPx: Float,
        playheadMs: Long,
        totalMs: Long,
        oldPxPerSecond: Float,
        newPxPerSecond: Float,
        tailPaddingPx: Float,
        viewportWidthPx: Float,
        usableViewportPx: Float = viewportWidthPx,
    ): Float {
        if (viewportWidthPx <= 0f || oldPxPerSecond <= 0f || newPxPerSecond <= 0f) return 0f
        fun contentWidth(scale: Float) =
            scrollContentWidthPx(xForTime(totalMs, scale), viewportWidthPx, usableViewportPx, tailPaddingPx)
        val newContentWidth = contentWidth(newPxPerSecond)
        if (newContentWidth <= viewportWidthPx) return 0f
        val oldContentWidth = contentWidth(oldPxPerSecond)
        val oldMaxScroll = (oldContentWidth - viewportWidthPx).coerceAtLeast(0f)
        val oldScrollPx = rawScrollPx.coerceIn(0f, oldMaxScroll)
        val phX = xForTime(playheadMs, oldPxPerSecond)
        val phLocal = phX - oldScrollPx
        val anchor = if (phLocal in 0f..viewportWidthPx) phLocal else viewportWidthPx / 2f
        return anchoredScrollPx(
            currentScrollPx = oldScrollPx,
            anchorViewportX = anchor,
            oldPxPerSecond = oldPxPerSecond,
            newPxPerSecond = newPxPerSecond,
            contentWidthPx = newContentWidth,
            viewportWidthPx = viewportWidthPx,
        )
    }

    /**
     * 播放或键盘微调时的自动滚屏跟随：
     * - 播放中接近右侧（> 92% 视口宽）自动翻页到左侧 15%，避免播放头走出视野且不频繁抖动；
     * - 键盘微调/跳转超出安全边距时把播放头平滑带回视口内。
     */
    fun followPlayheadScrollPx(
        playheadX: Float,
        currentScrollPx: Float,
        viewportWidthPx: Float,
        contentWidthPx: Float,
        isPlaying: Boolean,
    ): Float {
        if (viewportWidthPx <= 0f) return currentScrollPx.coerceAtLeast(0f)
        val maxScroll = (contentWidthPx - viewportWidthPx).coerceAtLeast(0f)
        if (maxScroll <= 0f) return 0f
        val clampedScroll = currentScrollPx.coerceIn(0f, maxScroll)
        val localX = playheadX - clampedScroll
        val rightTrigger = if (isPlaying) viewportWidthPx * 0.92f else (viewportWidthPx - 24f).coerceAtLeast(viewportWidthPx * 0.5f)
        val leftTrigger = if (isPlaying) 0f else 24f.coerceAtMost(viewportWidthPx * 0.25f)
        return when {
            localX > rightTrigger -> {
                val anchor = if (isPlaying) viewportWidthPx * 0.15f else viewportWidthPx * 0.75f
                (playheadX - anchor).coerceIn(0f, maxScroll)
            }
            localX < leftTrigger -> {
                val anchor = if (isPlaying) viewportWidthPx * 0.15f else viewportWidthPx * 0.25f
                (playheadX - anchor).coerceIn(0f, maxScroll)
            }
            else -> clampedScroll
        }
    }

    /** 标尺与时间码共用的标签格式化：小于 1 小时显示 `MM:SS`，超过 1 小时显示 `H:MM:SS` 防长录播数字挤成一团。 */
    fun formatRulerLabel(timeMs: Long): String {
        val totalSeconds = (timeMs.coerceAtLeast(0L) / 1000L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(java.util.Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(java.util.Locale.ROOT, "%02d:%02d", minutes, seconds)
        }
    }

    /**
     * 拖拽换位时的落点计算：
     *
     * 比较被拖块的中心点（[draggedCenter]）与其它未被拖动块的原生中心点，
     * 计算该块如果插入会排在第几位（[slotIndex]），以及落点指示线的 X 坐标（[indicatorX]）。
     * 其余块保持原地不动，彻底消除块与块之间的视觉重叠。
     */
    fun clipHitGeometry(
        visualLeftPx: Float,
        visualWidthPx: Float,
        minHitPx: Float = MIN_HIT_WIDTH_DP,
        handlePx: Float,
    ): ClipHitGeometry {
        val hitWidth = maxOf(visualWidthPx, minHitPx)
        val hitLeft = visualLeftPx + (visualWidthPx - hitWidth) / 2f
        val hitRight = hitLeft + hitWidth
        val handlesInside = hitWidth >= handlePx * 2f
        return ClipHitGeometry(
            hitLeftPx = hitLeft,
            hitWidthPx = hitWidth,
            leftHandlePx = if (handlesInside) hitLeft else hitLeft - handlePx,
            rightHandlePx = if (handlesInside) hitRight - handlePx else hitRight,
            handleWidthPx = handlePx,
        )
    }

    fun calculateDropTarget(
        homeX: FloatArray,
        widthsPx: List<Float>,
        draggingIndex: Int,
        dragOffsetPx: Float,
        gapPx: Float = 0f,
        insetPx: Float = 0f,
    ): DropTarget {
        if (homeX.isEmpty() || widthsPx.isEmpty() || draggingIndex !in widthsPx.indices) {
            return DropTarget(0, insetPx)
        }
        val n = widthsPx.size
        if (n == 1) {
            return DropTarget(0, homeX[0])
        }
        val draggedCenter = homeX[draggingIndex] + dragOffsetPx + widthsPx[draggingIndex] / 2f
        val otherIndices = (0 until n).filter { it != draggingIndex }
        val targetSlot = otherIndices.count { i -> (homeX[i] + widthsPx[i] / 2f) < draggedCenter }
        val indicatorX = when {
            targetSlot == 0 -> insetPx
            targetSlot >= otherIndices.size -> {
                val lastIdx = otherIndices.last()
                homeX[lastIdx] + widthsPx[lastIdx] + gapPx / 2f
            }
            else -> {
                val leftIdx = otherIndices[targetSlot - 1]
                homeX[leftIdx] + widthsPx[leftIdx] + gapPx / 2f
            }
        }
        return DropTarget(targetSlot, indicatorX)
    }

    /**
     * 基于指针内容坐标 [pointerContentX] 计算拖拽重排的插入槽位与竖线位置。
     *
     * 当超长片段拖过短片段时，用指针位置越过目标中点即可换位，不必把超宽片段的几何中心拽出屏幕。
     */
    fun calculateDropTargetByPointerX(
        homeX: FloatArray,
        widthsPx: List<Float>,
        draggingIndex: Int,
        pointerContentX: Float,
        gapPx: Float = 0f,
        insetPx: Float = 0f,
    ): DropTarget {
        if (homeX.isEmpty() || widthsPx.isEmpty() || draggingIndex !in widthsPx.indices) {
            return DropTarget(0, insetPx)
        }
        val n = widthsPx.size
        if (n == 1) {
            return DropTarget(0, homeX[0])
        }
        val otherIndices = (0 until n).filter { it != draggingIndex }
        val targetSlot = otherIndices.count { i -> (homeX[i] + widthsPx[i] / 2f) < pointerContentX }
        val indicatorX = when {
            targetSlot == 0 -> insetPx
            targetSlot >= otherIndices.size -> {
                val lastIdx = otherIndices.last()
                homeX[lastIdx] + widthsPx[lastIdx] + gapPx / 2f
            }
            else -> {
                val leftIdx = otherIndices[targetSlot - 1]
                homeX[leftIdx] + widthsPx[leftIdx] + gapPx / 2f
            }
        }
        return DropTarget(targetSlot, indicatorX)
    }
}

/** 单个片段在内容坐标系下的零漂移像素跨度。 */
data class SegmentSpanPx(
    val leftPx: Float,
    val widthPx: Float,
) {
    val rightPx: Float get() = leftPx + widthPx
}

/** 片段块裁切到当前视口后的可见绘制片。 */
data class VisibleBlockSlice(
    val screenLeftPx: Float,
    val clippedWidthPx: Float,
    val tilePhasePx: Float,
    val showsLeftEdge: Boolean,
    val showsRightEdge: Boolean,
)

/** 拖拽换位落点结果：目标插槽与指示线坐标。 */
data class DropTarget(
    val slotIndex: Int,
    val indicatorX: Float,
)

/**
 * 一个片段在轨道上的可交互几何。
 *
 * [hitLeftPx]/[hitWidthPx] 是**命中区**，与等比缩放的视觉宽度分开：0.5 秒的段在 4px/s 下
 * 视觉只有 2px，命中区仍然撑到 [TimelineMetrics.MIN_HIT_WIDTH_DP]，否则根本点不中。
 *
 * 手柄放在命中区内侧两端；命中区窄到装不下两个手柄时改放**外侧**，
 * 这样左右手柄永远不会互相覆盖（原先两个 8dp 手柄在 2dp 宽的块里完全重叠，左柄被右柄盖住）。
 */
data class ClipHitGeometry(
    val hitLeftPx: Float,
    val hitWidthPx: Float,
    val leftHandlePx: Float,
    val rightHandlePx: Float,
    val handleWidthPx: Float,
)

