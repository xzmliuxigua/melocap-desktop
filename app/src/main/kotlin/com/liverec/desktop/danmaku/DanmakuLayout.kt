package com.liverec.desktop.danmaku

import com.liverec.desktop.data.DanmakuStyleConfig
import java.util.Locale
import kotlin.math.round
import kotlin.math.roundToInt

/** 醒目留言（SC）可视化等比缩放的 4 个角拖拽手柄方位。 */
enum class SuperChatResizeHandle(val id: String) {
    TOP_LEFT("top_left"),
    TOP_RIGHT("top_right"),
    BOTTOM_LEFT("bottom_left"),
    BOTTOM_RIGHT("bottom_right"),
}

/**
 * 醒目留言（SC）卡片相对视频画幅的统一比例几何参数（预览、ASS 与 Skia 硬压制共用）。
 */
data class SuperChatMetrics(
    val scale: Float,
    val cardWidth: Float,
    val xLeft: Float,
    val yBottomStart: Float,
    val bottomMargin: Float,
    val cardGap: Float,
    val headerHeight: Float,
    val bodyPadX: Float,
    val bodyPadY: Float,
    val cornerRadius: Float,
    val fontSizePx: Float,
    val lineHeightPx: Float,
    val avatarSize: Float = 28f * scale,
    val avatarGap: Float = 8f * scale,
    val borderWidth: Float = 1.25f * scale,
    val headerUserFontSizePx: Float = (10f * scale).coerceAtLeast(DanmakuLayout.MIN_FONT_SIZE_PX),
    val headerPriceFontSizePx: Float = fontSizePx,
    /** 是否自顶向下堆叠（SC 位于视频上半屏时为 true，最新卡片贴顶、旧卡顺延向下）。 */
    val stackDownwards: Boolean = false,
    /** 向下堆叠时的顶边像素坐标；向上堆叠时为安全顶边距。 */
    val yTopStart: Float = 0f,
    /** 向下堆叠时的顶部内边距（dp 换算源）。 */
    val topMargin: Float = 0f,
)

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

    /** 描边透明度相对弹幕主透明度的系数（预览与烧录共用）。 */
    const val OUTLINE_ALPHA_FACTOR = 0.85f

    /** ASS 阴影背景透明度相对弹幕主透明度的系数。 */
    const val BACK_ALPHA_FACTOR = 0.50f

    /** 防止极小视口出现 0px 字号的最小保护下限。 */
    const val MIN_FONT_SIZE_PX = 4f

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

    /**
     * 预览与烧录共用的统一比例字号公式：`videoHeightPx / 32f * safeScale`。
     *
     * 不做 `12..64` 硬夹断，确保小窗口预览视频区 `dh` 与 1080p/4K 硬压制
     * 具有完全一致的「字号 / 视频高度」比例（`safeScale / 32f`）。
     */
    fun fontSizeFor(
        videoHeightPx: Float,
        fontScale: Float = DanmakuStyleConfig.DEFAULT_FONT_SCALE,
    ): Float {
        if (!videoHeightPx.isFinite() || videoHeightPx <= 0f) return MIN_FONT_SIZE_PX
        val safeScale = fontScale.takeIf { it.isFinite() }
            ?.coerceIn(DanmakuStyleConfig.MIN_FONT_SCALE, DanmakuStyleConfig.MAX_FONT_SCALE)
            ?: DanmakuStyleConfig.DEFAULT_FONT_SCALE
        return (videoHeightPx / 32f * safeScale).coerceAtLeast(MIN_FONT_SIZE_PX)
    }

    /** 保留原单参整数重载向后兼容，按统一比例公式四舍五入取整（1080→34、720→23）。 */
    fun fontSizeFor(frameHeightPx: Int): Int =
        fontSizeFor(frameHeightPx, DanmakuStyleConfig.DEFAULT_FONT_SCALE)

    /** 按视频画面高度与字号倍率计算整数像素字号（用于 ASS `Fontsize` 等整数字段）。 */
    fun fontSizeFor(videoHeightPx: Int, fontScale: Float): Int {
        if (videoHeightPx <= 0) return MIN_FONT_SIZE_PX.toInt()
        return fontSizeFor(videoHeightPx.toFloat(), fontScale)
            .roundToInt()
            .coerceAtLeast(MIN_FONT_SIZE_PX.toInt())
    }

    /** 滚动弹幕顶部留白（像素），预览、ASS 与 Skia 硬压制共用。 */
    fun topMarginFor(fontSizePx: Float): Float =
        if (fontSizePx.isFinite() && fontSizePx > 0f) fontSizePx else 0f

    /** 描边单侧外扩宽度（像素），预览、ASS 与 Skia 硬压制共用。 */
    fun outlineWidthFor(fontSizePx: Float): Float =
        if (fontSizePx.isFinite() && fontSizePx > 0f) fontSizePx * OUTLINE_SPACING else 0f

    /**
     * 按视频画面高度、单轨行高与弹幕区域占比计算可用轨道数（保留双参默认兼容）。
     *
     * 默认扣除顶部留白 `laneHeightPx / LANE_SPACING`（即 1 倍字高），确保 `areaRatio = 1.0f`
     * 或大字号下末轨底边也不会越出画面，且任意缩放分辨率下轨道数严格一致。
     */
    fun laneCountFor(
        videoHeightPx: Float,
        laneHeightPx: Float,
        areaRatio: Float = LANE_AREA_RATIO,
        topMarginPx: Float = laneHeightPx / LANE_SPACING,
    ): Int {
        if (!videoHeightPx.isFinite() || videoHeightPx <= 0f || !laneHeightPx.isFinite() || laneHeightPx <= 0f) {
            return 1
        }
        val safeArea = areaRatio.takeIf { it.isFinite() }
            ?.coerceIn(DanmakuStyleConfig.MIN_AREA_RATIO, DanmakuStyleConfig.MAX_AREA_RATIO)
            ?: LANE_AREA_RATIO
        val safeTop = topMarginPx.takeIf { it.isFinite() && it >= 0f } ?: 0f
        val usableHeight = (videoHeightPx * safeArea - safeTop).coerceAtLeast(laneHeightPx)
        return (usableHeight / laneHeightPx).toInt().coerceIn(1, MAX_LANES)
    }

    /** 按滚动速度倍率计算单条弹幕横穿画面的总耗时（毫秒）：倍率越大速度越快、耗时越短。 */
    fun travelMillisFor(speedFactor: Float = DanmakuStyleConfig.DEFAULT_SPEED_FACTOR): Long {
        val safeSpeed = speedFactor.takeIf { it.isFinite() }
            ?.coerceIn(DanmakuStyleConfig.MIN_SPEED_FACTOR, DanmakuStyleConfig.MAX_SPEED_FACTOR)
            ?: DanmakuStyleConfig.DEFAULT_SPEED_FACTOR
        return round(TRAVEL_MILLIS / safeSpeed.toDouble()).toLong().coerceAtLeast(1_000L)
    }

    /**
     * 将不透明度 `[0f, 1f]` 转为 ASS 两位大写十六进制透明字节：
     * `1.0f`（完全不透明）→ `"00"`，`0.0f`（完全透明）→ `"FF"`。
     */
    fun assAlphaHex(opacity: Float): String {
        val safeOpacity = opacity.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
            ?: DanmakuStyleConfig.DEFAULT_OPACITY
        val transparency = round((1.0 - safeOpacity.toDouble()) * 255.0).toInt().coerceIn(0, 255)
        return "%02X".format(Locale.ROOT, transparency)
    }

    /** 按不透明度缩放 0xAARRGGBB 色彩的 Alpha 通道（保留原 RGB 与基准透明比例）。 */
    fun scaleArgbAlpha(argb: Int, opacity: Float): Int {
        val safeOpacity = opacity.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
            ?: DanmakuStyleConfig.DEFAULT_OPACITY
        val baseAlpha = (argb ushr 24) and 0xFF
        val scaledAlpha = round(baseAlpha * safeOpacity.toDouble()).toInt().coerceIn(0, 255)
        return (scaledAlpha shl 24) or (argb and 0x00FFFFFF)
    }

    /** 计算醒目留言（SC）卡片相对视频画幅与 `fontScale` 的统一比例尺寸（默认左下角位置）。 */
    fun superChatMetricsFor(
        videoWidthPx: Float,
        videoHeightPx: Float,
        fontScale: Float = DanmakuStyleConfig.DEFAULT_FONT_SCALE,
    ): SuperChatMetrics = superChatMetricsFor(
        videoWidthPx = videoWidthPx,
        videoHeightPx = videoHeightPx,
        style = DanmakuStyleConfig(fontScale = fontScale),
    )

    /** 计算醒目留言（SC）卡片相对视频画幅与完整弹幕样式（含独立缩放、自定义位置与堆叠方向）的统一比例几何参数。 */
    fun superChatMetricsFor(
        videoWidthPx: Float,
        videoHeightPx: Float,
        style: DanmakuStyleConfig,
    ): SuperChatMetrics {
        val clean = style.sanitized()
        val safeW = videoWidthPx.takeIf { it.isFinite() && it > 0f } ?: 1280f
        val safeH = videoHeightPx.takeIf { it.isFinite() && it > 0f } ?: 720f
        val safeScScale = clean.effectiveSuperChatScale
        val baseScale = (minOf(safeW, safeH) / 720f).coerceIn(0.25f, 3.0f)
        val scale = baseScale * safeScScale
        val fontSize = (11.5f * scale).coerceAtLeast(MIN_FONT_SIZE_PX)
        val userFontSize = (10f * scale).coerceAtLeast(MIN_FONT_SIZE_PX)
        val lineHeight = fontSize * 1.32f
        val headerHeight = 42f * scale
        val bodyPadX = 10f * scale
        val bodyPadY = 7f * scale
        val cardWidth = (240f * scale).coerceAtMost(safeW * 0.9f)

        val maxX = (safeW - cardWidth).coerceAtLeast(0f)
        val xLeft = if (clean.superChatPosX != null) {
            // 自定义位置允许真正 0px 贴合左右边缘
            (clean.superChatPosX * safeW).coerceIn(0f, maxX)
        } else {
            (safeW * DanmakuStyleConfig.DEFAULT_SC_POS_X).coerceAtMost(maxX)
        }

        val hasCustomY = clean.superChatPosY != null
        val anchorNormY = clean.superChatPosY ?: DanmakuStyleConfig.DEFAULT_SC_BOTTOM_POS_Y
        val stackDownwards = anchorNormY < 0.5f
        val minSingleCardH = headerHeight + lineHeight + bodyPadY * 2f
        val yTopStart: Float
        val topMargin: Float
        val yBottomStart: Float
        val bottomMargin: Float
        if (hasCustomY) {
            // 自定义位置允许真正 0px 贴合上下边缘
            if (stackDownwards) {
                val maxTop = (safeH - minSingleCardH).coerceAtLeast(0f)
                yTopStart = (anchorNormY * safeH).coerceIn(0f, maxTop)
                topMargin = yTopStart
                yBottomStart = safeH
                bottomMargin = 0f
            } else {
                val minBottom = minSingleCardH.coerceAtMost(safeH)
                yBottomStart = (anchorNormY * safeH).coerceIn(minBottom, safeH)
                bottomMargin = (safeH - yBottomStart).coerceAtLeast(0f)
                yTopStart = 0f
                topMargin = 0f
            }
        } else {
            val defaultPadY = safeH * DanmakuStyleConfig.DEFAULT_SC_TOP_POS_Y
            val maxBottom = (safeH - defaultPadY).coerceAtLeast(0f)
            val minBottom = (minSingleCardH + defaultPadY).coerceAtMost(maxBottom)
            yBottomStart = (anchorNormY * safeH).coerceIn(minBottom, maxBottom)
            bottomMargin = (safeH - yBottomStart).coerceAtLeast(0f)
            yTopStart = defaultPadY
            topMargin = 0f
        }

        return SuperChatMetrics(
            scale = scale,
            cardWidth = cardWidth,
            xLeft = xLeft,
            yBottomStart = yBottomStart,
            bottomMargin = bottomMargin,
            cardGap = 6f * scale,
            headerHeight = headerHeight,
            bodyPadX = bodyPadX,
            bodyPadY = bodyPadY,
            cornerRadius = 8f * scale,
            fontSizePx = fontSize,
            lineHeightPx = lineHeight,
            avatarSize = 28f * scale,
            avatarGap = 8f * scale,
            borderWidth = 1.25f * scale,
            headerUserFontSizePx = userFontSize,
            headerPriceFontSizePx = fontSize,
            stackDownwards = stackDownwards,
            yTopStart = yTopStart,
            topMargin = topMargin,
        )
    }

    /** 判断 SC 当前是否仍占用视频左下角区域（用于决定是否缩窄右下角礼物横幅宽度）。 */
    fun superChatOccupiesBottomLeft(
        metrics: SuperChatMetrics,
        videoWidthPx: Float,
        videoHeightPx: Float,
    ): Boolean {
        val safeW = videoWidthPx.takeIf { it.isFinite() && it > 0f } ?: 1280f
        val safeH = videoHeightPx.takeIf { it.isFinite() && it > 0f } ?: 720f
        return !metrics.stackDownwards &&
            metrics.xLeft < safeW * 0.45f &&
            metrics.yBottomStart > safeH * 0.55f
    }

    /** 估算单张典型 2 行 SC 卡片的参考高度（用于可视化拖拽框体定位与边界钳位）。 */
    fun estimatedSuperChatBoxHeight(metrics: SuperChatMetrics): Float =
        metrics.headerHeight + metrics.lineHeightPx * 2f + metrics.bodyPadY * 2f

    /**
     * 在视频内容矩形内按像素位移更新 SC 归一化位置，允许真正 0px 贴合四边，并附带边缘/水平居中轻磁吸。
     */
    fun applySuperChatDragMove(
        style: DanmakuStyleConfig,
        videoWidthPx: Float,
        videoHeightPx: Float,
        deltaXPx: Float,
        deltaYPx: Float,
        boxHeightPx: Float = 0f,
        snapThresholdPx: Float = 8f,
    ): DanmakuStyleConfig {
        val clean = style.sanitized()
        val safeW = videoWidthPx.takeIf { it.isFinite() && it > 1f } ?: return clean
        val safeH = videoHeightPx.takeIf { it.isFinite() && it > 1f } ?: return clean
        val metrics = superChatMetricsFor(safeW, safeH, clean)
        val stackH = (boxHeightPx.takeIf { it.isFinite() && it > 1f } ?: estimatedSuperChatBoxHeight(metrics))
            .coerceAtMost((safeH * 0.7f).coerceAtLeast(metrics.headerHeight))

        val maxX = (safeW - metrics.cardWidth).coerceAtLeast(0f)
        val maxTop = (safeH - stackH).coerceAtLeast(0f)

        val curTop = if (metrics.stackDownwards) {
            metrics.yTopStart
        } else {
            (metrics.yBottomStart - stackH).coerceIn(0f, maxTop)
        }
        val rawLeft = (metrics.xLeft + deltaXPx).coerceIn(0f, maxX)
        val rawTop = (curTop + deltaYPx).coerceIn(0f, maxTop)

        val centerX = maxX * 0.5f
        val normX = when {
            kotlin.math.abs(rawLeft) <= snapThresholdPx -> 0f
            kotlin.math.abs(rawLeft - maxX) <= snapThresholdPx -> DanmakuStyleConfig.RIGHT_PINNED_SC_POS_X
            kotlin.math.abs(rawLeft - centerX) <= snapThresholdPx -> quantizeRatio(centerX / safeW)
            else -> quantizeRatio(rawLeft / safeW)
        }

        val stackCenterNormY = (rawTop + stackH * 0.5f) / safeH
        val normY = if (stackCenterNormY < 0.5f) {
            val snappedTop = if (kotlin.math.abs(rawTop) <= snapThresholdPx) 0f else rawTop
            quantizeRatio((snappedTop / safeH).coerceIn(0f, 0.495f))
        } else {
            val rawBottom = (rawTop + stackH).coerceIn(stackH, safeH)
            val snappedBottom = if (kotlin.math.abs(rawBottom - safeH) <= snapThresholdPx) safeH else rawBottom
            quantizeRatio((snappedBottom / safeH).coerceIn(0.505f, 1f))
        }

        return clean.copy(superChatPosX = normX, superChatPosY = normY)
    }

    /**
     * 拖拉 SC 调整框四个角等比缩放 `superChatScale`（`0.5f..2.0f`），并严格锚定对角边不漂移。
     */
    fun applySuperChatResizeHandle(
        handle: SuperChatResizeHandle,
        startStyle: DanmakuStyleConfig,
        videoWidthPx: Float,
        videoHeightPx: Float,
        deltaXPx: Float,
        deltaYPx: Float,
        startBoxHeightPx: Float = 0f,
    ): DanmakuStyleConfig {
        val clean = startStyle.sanitized()
        val safeW = videoWidthPx.takeIf { it.isFinite() && it > 1f } ?: return clean
        val safeH = videoHeightPx.takeIf { it.isFinite() && it > 1f } ?: return clean
        val startMetrics = superChatMetricsFor(safeW, safeH, clean)
        val startScale = clean.effectiveSuperChatScale
        val startW = startMetrics.cardWidth.coerceAtLeast(1f)
        val startH = (startBoxHeightPx.takeIf { it.isFinite() && it > 1f } ?: estimatedSuperChatBoxHeight(startMetrics))
            .coerceAtMost((safeH * 0.7f).coerceAtLeast(startMetrics.headerHeight))
            .coerceAtLeast(1f)
        val startLeft = startMetrics.xLeft
        val startRight = (startLeft + startW).coerceAtMost(safeW)
        val startTop = if (startMetrics.stackDownwards) {
            startMetrics.yTopStart
        } else {
            (startMetrics.yBottomStart - startH).coerceIn(0f, (safeH - startH).coerceAtLeast(0f))
        }
        val startBottom = (startTop + startH).coerceAtMost(safeH)

        val dirX = when (handle) {
            SuperChatResizeHandle.TOP_RIGHT, SuperChatResizeHandle.BOTTOM_RIGHT -> 1f
            SuperChatResizeHandle.TOP_LEFT, SuperChatResizeHandle.BOTTOM_LEFT -> -1f
        }
        val dirY = when (handle) {
            SuperChatResizeHandle.BOTTOM_LEFT, SuperChatResizeHandle.BOTTOM_RIGHT -> 1f
            SuperChatResizeHandle.TOP_LEFT, SuperChatResizeHandle.TOP_RIGHT -> -1f
        }

        val scaleRatioX = (startW + dirX * deltaXPx) / startW
        val scaleRatioY = (startH + dirY * deltaYPx) / startH
        val rawFactor = scaleRatioX * 0.65f + scaleRatioY * 0.35f
        val desiredScale = (startScale * rawFactor)
            .coerceIn(DanmakuStyleConfig.MIN_SC_SCALE, DanmakuStyleConfig.MAX_SC_SCALE)
        val steppedScale = (round(desiredScale * 100.0) / 100.0).toFloat()
            .coerceIn(DanmakuStyleConfig.MIN_SC_SCALE, DanmakuStyleConfig.MAX_SC_SCALE)

        val resizedProbe = superChatMetricsFor(
            videoWidthPx = safeW,
            videoHeightPx = safeH,
            style = clean.copy(superChatScale = steppedScale),
        )
        val newW = resizedProbe.cardWidth
        // 直接按 resizedProbe 计算真实盒高（兼容极小视口下字号触碰 MIN_FONT_SIZE_PX 下限时的非线性变化）
        val newH = estimatedSuperChatBoxHeight(resizedProbe)
            .coerceAtMost((safeH * 0.7f).coerceAtLeast(resizedProbe.headerHeight))
        val maxX = (safeW - newW).coerceAtLeast(0f)

        val anchorRight = handle == SuperChatResizeHandle.TOP_LEFT || handle == SuperChatResizeHandle.BOTTOM_LEFT
        val newNormX = if (anchorRight) {
            val newLeft = (startRight - newW).coerceIn(0f, maxX)
            when {
                startRight >= safeW - 1.5f -> DanmakuStyleConfig.RIGHT_PINNED_SC_POS_X
                newLeft <= 0.5f -> 0f
                else -> quantizeRatio(newLeft / safeW)
            }
        } else {
            val newLeft = startLeft.coerceIn(0f, maxX)
            when {
                startLeft <= 1.5f -> 0f
                newLeft >= maxX - 0.5f -> DanmakuStyleConfig.RIGHT_PINNED_SC_POS_X
                else -> quantizeRatio(newLeft / safeW)
            }
        }

        val anchorBottom = handle == SuperChatResizeHandle.TOP_LEFT || handle == SuperChatResizeHandle.TOP_RIGHT
        val newNormY = if (anchorBottom) {
            val anchoredBottom = startBottom.coerceIn(newH.coerceAtMost(safeH), safeH)
            if (startMetrics.stackDownwards) {
                val newTop = (anchoredBottom - newH).coerceIn(0f, (safeH - newH).coerceAtLeast(0f))
                if (newTop / safeH < 0.5f) {
                    if (newTop <= 0.5f) 0f else quantizeRatio((newTop / safeH).coerceIn(0f, 0.495f))
                } else {
                    if (anchoredBottom >= safeH - 1.5f) 1f else quantizeRatio((anchoredBottom / safeH).coerceIn(0.505f, 1f))
                }
            } else {
                if (anchoredBottom >= safeH - 1.5f) 1f else quantizeRatio((anchoredBottom / safeH).coerceIn(0.505f, 1f))
            }
        } else {
            val anchoredTop = startTop.coerceIn(0f, (safeH - newH).coerceAtLeast(0f))
            if (!startMetrics.stackDownwards) {
                val newBottom = (anchoredTop + newH).coerceIn(newH.coerceAtMost(safeH), safeH)
                if (newBottom / safeH >= 0.5f) {
                    if (newBottom >= safeH - 1.5f) 1f else quantizeRatio((newBottom / safeH).coerceIn(0.505f, 1f))
                } else {
                    if (anchoredTop <= 0.5f) 0f else quantizeRatio((anchoredTop / safeH).coerceIn(0f, 0.495f))
                }
            } else {
                if (anchoredTop <= 1.5f) 0f else quantizeRatio((anchoredTop / safeH).coerceIn(0f, 0.495f))
            }
        }

        return clean.copy(
            superChatScale = steppedScale,
            superChatPosX = newNormX,
            superChatPosY = newNormY,
        )
    }

    private fun quantizeRatio(raw: Float): Float =
        (round(raw.coerceIn(0f, 1f) * 10_000.0) / 10_000.0).toFloat()
}
