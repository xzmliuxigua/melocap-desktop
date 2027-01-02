package com.liverec.desktop.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.liverec.desktop.data.MultiViewLayout
import com.liverec.desktop.data.MultiViewWindowRect
import com.liverec.desktop.multiview.MultiViewTileSnapshot
import com.liverec.desktop.ui.components.AppMotion
import com.liverec.desktop.ui.theme.AppleColors
import kotlinx.coroutines.launch
import java.awt.Cursor
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 网格分割条键名（与持久化 `MultiViewPrefs.gridSplitRatios` 对应）。
 */
internal object MultiViewSplitKeys {
    const val DUAL_X = "dual_x"
    const val ONE_PLUS_TWO_X = "one_plus_two_x"
    const val ONE_PLUS_TWO_Y = "one_plus_two_y"
    const val GRID_2X2_X = "grid_2x2_x"
    const val GRID_2X2_Y = "grid_2x2_y"
    const val ONE_PLUS_FIVE_X = "one_plus_five_x"
    const val ONE_PLUS_FIVE_Y = "one_plus_five_y"
}

/** 自由窗口边缘/四角缩放方向掩码。 */
internal enum class FreeformResizeEdge(val dxLeft: Int, val dxRight: Int, val dyTop: Int, val dyBottom: Int, val awtCursor: Int) {
    LEFT(-1, 0, 0, 0, Cursor.W_RESIZE_CURSOR),
    RIGHT(0, 1, 0, 0, Cursor.E_RESIZE_CURSOR),
    TOP(0, 0, -1, 0, Cursor.N_RESIZE_CURSOR),
    BOTTOM(0, 0, 0, 1, Cursor.S_RESIZE_CURSOR),
    TOP_LEFT(-1, 0, -1, 0, Cursor.NW_RESIZE_CURSOR),
    TOP_RIGHT(0, 1, -1, 0, Cursor.NE_RESIZE_CURSOR),
    BOTTOM_LEFT(-1, 0, 0, 1, Cursor.SW_RESIZE_CURSOR),
    BOTTOM_RIGHT(0, 1, 0, 1, Cursor.SE_RESIZE_CURSOR),
}

internal data class SplitHandleSpec(
    val key: String,
    val horizontalAxis: Boolean, // true = 竖直分割线，左右拖动调节 X 比例；false = 水平分割线，上下拖动调节 Y 比例
    val xPx: Float,
    val yPx: Float,
    val lengthPx: Float,
    val spanOriginPx: Float,
    val spanTotalPx: Float,
    val currentRatio: Float,
)

internal data class ComputedMultiViewGeometry(
    val tileRects: Map<Int, Rect>,
    val splitHandles: List<SplitHandleSpec>,
)

/**
 * 纯几何布局引擎：
 * - 所有 6 种网格布局在默认比例下与原始 `Row`/`Column` weight + `5.dp` 缝隙像素 100% 等价；
 * - 支持网格分割条自定义比例（`splitRatios`）；
 * - 支持 `FREEFORM` 自由窗口归一化坐标映射到画布像素矩形。
 */
internal fun computeMultiViewGeometry(
    layout: MultiViewLayout,
    canvasW: Float,
    canvasH: Float,
    gapPx: Float,
    splitRatios: Map<String, Float>,
    freeformRects: Map<Int, MultiViewWindowRect>,
): ComputedMultiViewGeometry {
    if (canvasW <= 1f || canvasH <= 1f) {
        return ComputedMultiViewGeometry(emptyMap(), emptyList())
    }
    val rects = LinkedHashMap<Int, Rect>(layout.slotCount)
    val handles = ArrayList<SplitHandleSpec>(2)

    when (layout) {
        MultiViewLayout.SINGLE -> {
            rects[0] = Rect(0f, 0f, canvasW, canvasH)
        }
        MultiViewLayout.DUAL -> {
            val rx = (splitRatios[MultiViewSplitKeys.DUAL_X] ?: 0.5f).coerceIn(0.22f, 0.78f)
            val usableW = (canvasW - gapPx).coerceAtLeast(2f)
            val leftW = usableW * rx
            val rightX = leftW + gapPx
            val rightW = (canvasW - rightX).coerceAtLeast(1f)
            rects[0] = Rect(0f, 0f, leftW, canvasH)
            rects[1] = Rect(rightX, 0f, rightX + rightW, canvasH)
            handles += SplitHandleSpec(
                key = MultiViewSplitKeys.DUAL_X,
                horizontalAxis = true,
                xPx = leftW + gapPx / 2f,
                yPx = 0f,
                lengthPx = canvasH,
                spanOriginPx = 0f,
                spanTotalPx = usableW,
                currentRatio = rx,
            )
        }
        MultiViewLayout.ONE_PLUS_TWO -> {
            val rx = (splitRatios[MultiViewSplitKeys.ONE_PLUS_TWO_X] ?: (2f / 3f)).coerceIn(0.28f, 0.78f)
            val ry = (splitRatios[MultiViewSplitKeys.ONE_PLUS_TWO_Y] ?: 0.5f).coerceIn(0.24f, 0.76f)
            val usableW = (canvasW - gapPx).coerceAtLeast(2f)
            val usableH = (canvasH - gapPx).coerceAtLeast(2f)
            val leftW = usableW * rx
            val rightX = leftW + gapPx
            val topH = usableH * ry
            val botY = topH + gapPx
            rects[0] = Rect(0f, 0f, leftW, canvasH)
            rects[1] = Rect(rightX, 0f, canvasW, topH)
            rects[2] = Rect(rightX, botY, canvasW, canvasH)
            handles += SplitHandleSpec(
                key = MultiViewSplitKeys.ONE_PLUS_TWO_X,
                horizontalAxis = true,
                xPx = leftW + gapPx / 2f,
                yPx = 0f,
                lengthPx = canvasH,
                spanOriginPx = 0f,
                spanTotalPx = usableW,
                currentRatio = rx,
            )
            handles += SplitHandleSpec(
                key = MultiViewSplitKeys.ONE_PLUS_TWO_Y,
                horizontalAxis = false,
                xPx = rightX,
                yPx = topH + gapPx / 2f,
                lengthPx = (canvasW - rightX).coerceAtLeast(1f),
                spanOriginPx = 0f,
                spanTotalPx = usableH,
                currentRatio = ry,
            )
        }
        MultiViewLayout.GRID_2X2 -> {
            val rx = (splitRatios[MultiViewSplitKeys.GRID_2X2_X] ?: 0.5f).coerceIn(0.24f, 0.76f)
            val ry = (splitRatios[MultiViewSplitKeys.GRID_2X2_Y] ?: 0.5f).coerceIn(0.24f, 0.76f)
            val usableW = (canvasW - gapPx).coerceAtLeast(2f)
            val usableH = (canvasH - gapPx).coerceAtLeast(2f)
            val leftW = usableW * rx
            val rightX = leftW + gapPx
            val topH = usableH * ry
            val botY = topH + gapPx
            rects[0] = Rect(0f, 0f, leftW, topH)
            rects[1] = Rect(rightX, 0f, canvasW, topH)
            rects[2] = Rect(0f, botY, leftW, canvasH)
            rects[3] = Rect(rightX, botY, canvasW, canvasH)
            handles += SplitHandleSpec(
                key = MultiViewSplitKeys.GRID_2X2_X,
                horizontalAxis = true,
                xPx = leftW + gapPx / 2f,
                yPx = 0f,
                lengthPx = canvasH,
                spanOriginPx = 0f,
                spanTotalPx = usableW,
                currentRatio = rx,
            )
            handles += SplitHandleSpec(
                key = MultiViewSplitKeys.GRID_2X2_Y,
                horizontalAxis = false,
                xPx = 0f,
                yPx = topH + gapPx / 2f,
                lengthPx = canvasW,
                spanOriginPx = 0f,
                spanTotalPx = usableH,
                currentRatio = ry,
            )
        }
        MultiViewLayout.ONE_PLUS_FIVE -> {
            val rx = (splitRatios[MultiViewSplitKeys.ONE_PLUS_FIVE_X] ?: (2f / 3f)).coerceIn(0.30f, 0.78f)
            val ry = (splitRatios[MultiViewSplitKeys.ONE_PLUS_FIVE_Y] ?: (2f / 3f)).coerceIn(0.34f, 0.78f)
            val usableW = (canvasW - gapPx).coerceAtLeast(2f)
            val usableH = (canvasH - gapPx).coerceAtLeast(2f)
            val topH = usableH * ry
            val botY = topH + gapPx
            val heroW = usableW * rx
            val rightX = heroW + gapPx
            val sideH = ((topH - gapPx) / 2f).coerceAtLeast(1f)
            rects[0] = Rect(0f, 0f, heroW, topH)
            rects[1] = Rect(rightX, 0f, canvasW, sideH)
            rects[2] = Rect(rightX, sideH + gapPx, canvasW, topH)
            val botCellW = ((canvasW - gapPx * 2f) / 3f).coerceAtLeast(1f)
            rects[3] = Rect(0f, botY, botCellW, canvasH)
            rects[4] = Rect(botCellW + gapPx, botY, botCellW * 2f + gapPx, canvasH)
            rects[5] = Rect((botCellW + gapPx) * 2f, botY, canvasW, canvasH)
            handles += SplitHandleSpec(
                key = MultiViewSplitKeys.ONE_PLUS_FIVE_X,
                horizontalAxis = true,
                xPx = heroW + gapPx / 2f,
                yPx = 0f,
                lengthPx = topH,
                spanOriginPx = 0f,
                spanTotalPx = usableW,
                currentRatio = rx,
            )
            handles += SplitHandleSpec(
                key = MultiViewSplitKeys.ONE_PLUS_FIVE_Y,
                horizontalAxis = false,
                xPx = 0f,
                yPx = topH + gapPx / 2f,
                lengthPx = canvasW,
                spanOriginPx = 0f,
                spanTotalPx = usableH,
                currentRatio = ry,
            )
        }
        MultiViewLayout.GRID_3X3 -> {
            val cw = ((canvasW - gapPx * 2f) / 3f).coerceAtLeast(1f)
            val ch = ((canvasH - gapPx * 2f) / 3f).coerceAtLeast(1f)
            for (r in 0 until 3) {
                val top = r * (ch + gapPx)
                val bottom = if (r == 2) canvasH else top + ch
                for (c in 0 until 3) {
                    val left = c * (cw + gapPx)
                    val right = if (c == 2) canvasW else left + cw
                    rects[r * 3 + c] = Rect(left, top, right, bottom)
                }
            }
        }
        MultiViewLayout.STRIP_1X3, MultiViewLayout.STRIP_1X4 -> {
            val cols = layout.slotCount
            val cw = ((canvasW - gapPx * (cols - 1)) / cols.toFloat()).coerceAtLeast(1f)
            for (c in 0 until cols) {
                val left = c * (cw + gapPx)
                val right = if (c == cols - 1) canvasW else left + cw
                rects[c] = Rect(left, 0f, right, canvasH)
            }
        }
        MultiViewLayout.FREEFORM -> {
            for (slot in 0 until layout.slotCount) {
                val norm = freeformRects[slot]?.sanitized() ?: fallbackFreeformRect(slot)
                val l = norm.x * canvasW
                val t = norm.y * canvasH
                val w = (norm.width * canvasW).coerceAtLeast(1f)
                val h = (norm.height * canvasH).coerceAtLeast(1f)
                rects[slot] = Rect(l, t, (l + w).coerceAtMost(canvasW), (t + h).coerceAtMost(canvasH))
            }
        }
    }

    return ComputedMultiViewGeometry(rects, handles)
}

internal fun fallbackFreeformRect(slotIndex: Int): MultiViewWindowRect {
    val cols = 2
    val gap = 0.012f
    val cw = (1f - gap * 3f) / 2f
    val ch = (1f - gap * 3f) / 2f
    val idx = slotIndex % 4
    val c = idx % cols
    val r = idx / cols
    val cascade = (slotIndex / 4) * 0.04f
    return MultiViewWindowRect(
        x = (gap + c * (cw + gap) + cascade).coerceAtMost(1f - cw),
        y = (gap + r * (ch + gap) + cascade).coerceAtMost(1f - ch),
        width = cw,
        height = ch,
        zIndex = slotIndex,
    ).sanitized()
}

/**
 * 自由窗口拖动/缩放时的磁吸辅助结果。
 */
internal data class FreeformSnapResult(
    val rect: MultiViewWindowRect,
    val verticalGuideX: Float? = null,
    val horizontalGuideY: Float? = null,
)

/**
 * 自由窗口磁吸对齐计算：靠近画布边缘或相邻窗口边缘 8px 内自动轻柔磁吸，返回对齐后的归一化矩形与极细辅助线坐标。
 */
internal fun snapFreeformMove(
    candidate: MultiViewWindowRect,
    otherRects: List<MultiViewWindowRect>,
    canvasW: Float,
    canvasH: Float,
    snapThresholdPx: Float = 8f,
): FreeformSnapResult {
    if (canvasW <= 1f || canvasH <= 1f) return FreeformSnapResult(candidate.sanitized())
    val threshX = (snapThresholdPx / canvasW).coerceIn(0.002f, 0.03f)
    val threshY = (snapThresholdPx / canvasH).coerceIn(0.002f, 0.03f)

    var bestX = candidate.x
    var bestDistX = threshX
    var guideX: Float? = null

    val xTargets = ArrayList<Float>(otherRects.size * 2 + 3)
    xTargets += 0f
    xTargets += 0.5f
    xTargets += 1f
    for (o in otherRects) {
        xTargets += o.x
        xTargets += (o.x + o.width)
    }
    for (t in xTargets) {
        val dLeft = abs(candidate.x - t)
        if (dLeft < bestDistX) {
            bestDistX = dLeft
            bestX = t
            guideX = t
        }
        val dRight = abs((candidate.x + candidate.width) - t)
        if (dRight < bestDistX) {
            bestDistX = dRight
            bestX = t - candidate.width
            guideX = t
        }
    }

    var bestY = candidate.y
    var bestDistY = threshY
    var guideY: Float? = null

    val yTargets = ArrayList<Float>(otherRects.size * 2 + 3)
    yTargets += 0f
    yTargets += 0.5f
    yTargets += 1f
    for (o in otherRects) {
        yTargets += o.y
        yTargets += (o.y + o.height)
    }
    for (t in yTargets) {
        val dTop = abs(candidate.y - t)
        if (dTop < bestDistY) {
            bestDistY = dTop
            bestY = t
            guideY = t
        }
        val dBottom = abs((candidate.y + candidate.height) - t)
        if (dBottom < bestDistY) {
            bestDistY = dBottom
            bestY = t - candidate.height
            guideY = t
        }
    }

    return FreeformSnapResult(
        rect = candidate.copy(x = bestX, y = bestY).sanitized(),
        verticalGuideX = guideX,
        horizontalGuideY = guideY,
    )
}

/**
 * 监控室统一物理动效画布：
 * - 统一承载全部 6 种网格布局、单格聚焦放大以及全新的「自由窗口」排版模式；
 * - 所有已绑定格位按 `streamerId` 稳定 `key` 存活：切布局、导播切台、拖拽互换与进退聚焦时，
 *   画面与实时弹幕不断流、不重建、不闪烁，以 220ms `EaseOutFluid` 物理轨迹丝滑滑移形变；
 * - 窗口缩放、拖动分割条或拖拉自由窗口时自动切至 0ms 零延迟跟手追踪；
 * - 首次挂载直接落位到目标像素坐标，保证确定性像素对齐。
 */
@Composable
internal fun AnimatedMultiViewCanvas(
    layout: MultiViewLayout,
    tiles: List<MultiViewTileSnapshot>,
    focusedSlotIndex: Int?,
    splitRatios: Map<String, Float>,
    freeformRects: Map<Int, MultiViewWindowRect>,
    onSplitRatioChange: (key: String, ratio: Float, persist: Boolean) -> Unit,
    onSplitRatioReset: (key: String) -> Unit,
    onFreeformRectChange: (slotIndex: Int, rect: MultiViewWindowRect, persist: Boolean) -> Unit,
    onFreeformBringToFront: (slotIndex: Int) -> Unit,
    modifier: Modifier = Modifier,
    tileContent: @Composable (slotIndex: Int, tile: MultiViewTileSnapshot, isFreeformWindow: Boolean, freeformDragModifier: Modifier) -> Unit,
) {
    val density = LocalDensity.current
    val gapPx = with(density) { 5.dp.toPx() }
    var isDividerDragging by remember { mutableStateOf(false) }
    var activeFreeformDragSlot by remember { mutableStateOf<Int?>(null) }
    var snapGuideX by remember { mutableStateOf<Float?>(null) }
    var snapGuideY by remember { mutableStateOf<Float?>(null) }

    BoxWithConstraints(modifier = modifier) {
        val canvasW = constraints.maxWidth.toFloat()
        val canvasH = constraints.maxHeight.toFloat()
        if (canvasW <= 1f || canvasH <= 1f) return@BoxWithConstraints

        // 检测外部窗口本身是否在缩放（窗口缩放时所有格位 0ms 同步贴合，不拖影）
        var prevCanvasW by remember { mutableStateOf(canvasW) }
        var prevCanvasH by remember { mutableStateOf(canvasH) }
        val canvasResizedNow = abs(canvasW - prevCanvasW) > 0.5f || abs(canvasH - prevCanvasH) > 0.5f
        if (canvasResizedNow) {
            prevCanvasW = canvasW
            prevCanvasH = canvasH
        }

        val geometry = remember(layout, canvasW, canvasH, gapPx, splitRatios, freeformRects) {
            computeMultiViewGeometry(
                layout = layout,
                canvasW = canvasW,
                canvasH = canvasH,
                gapPx = gapPx,
                splitRatios = splitRatios,
                freeformRects = freeformRects,
            )
        }

        val isFreeform = layout == MultiViewLayout.FREEFORM
        val hasFocus = focusedSlotIndex != null && focusedSlotIndex in tiles.indices

        // 自由窗口模式只显示已绑定的窗口；若全空则默认展示前 4 个可点击/可拖拽窗口引导添加
        val visibleSlots: List<Int> = remember(layout, tiles, focusedSlotIndex, freeformRects) {
            if (isFreeform) {
                val bound = tiles.filter { !it.streamerId.isNullOrBlank() }.map { it.slotIndex }
                val base = if (bound.isNotEmpty()) bound else listOf(0, 1, 2, 3).filter { it in tiles.indices }
                base.sortedBy { idx ->
                    val z = freeformRects[idx]?.zIndex ?: idx
                    if (idx == focusedSlotIndex) Int.MAX_VALUE else z
                }
            } else {
                val all = (0 until layout.slotCount).filter { it in tiles.indices }
                if (hasFocus) {
                    // 把聚焦格放到渲染列表末尾，保证自然覆盖在其它退场格上方
                    all.filter { it != focusedSlotIndex } + focusedSlotIndex
                } else {
                    all
                }
            }
        }

        // 记录首次挂起是否已经聚焦（保证测试首帧聚焦态不暴露隐藏非聚焦格语义节点）
        var everRenderedUnfocused by remember { mutableStateOf(!hasFocus) }
        if (!hasFocus) everRenderedUnfocused = true

        for (slotIdx in visibleSlots) {
            val tile = tiles[slotIdx]
            val isFocusedTile = hasFocus && focusedSlotIndex == slotIdx
            val hiddenByFocus = hasFocus && !isFocusedTile
            if (hiddenByFocus && !everRenderedUnfocused) continue

            val stableKey = tile.streamerId?.let { "stream:$it" } ?: "empty:$slotIdx"
            val baseRect = geometry.tileRects[slotIdx] ?: Rect(0f, 0f, canvasW, canvasH)
            val targetRect = if (isFocusedTile) Rect(0f, 0f, canvasW, canvasH) else baseRect
            val targetAlpha = if (hiddenByFocus) 0f else 1f
            val targetScale = if (hiddenByFocus) 0.965f else 1f
            val immediate = canvasResizedNow || isDividerDragging || activeFreeformDragSlot == slotIdx
            val tileZ = when {
                isFocusedTile -> 100f
                isFreeform -> ((freeformRects[slotIdx]?.zIndex ?: slotIdx) + 1).toFloat()
                else -> 0f
            }

            key(stableKey) {
                AnimatedTileFrame(
                    targetRect = targetRect,
                    targetAlpha = targetAlpha,
                    targetScale = targetScale,
                    immediate = immediate,
                    zIndex = tileZ,
                    hideWhenInvisible = hiddenByFocus,
                ) {
                    val latestFreeformRects by rememberUpdatedState(freeformRects)
                    val latestCanvasW by rememberUpdatedState(canvasW)
                    val latestCanvasH by rememberUpdatedState(canvasH)
                    val latestSlotIdx by rememberUpdatedState(slotIdx)

                    val freeformMoveModifier = if (isFreeform && !isFocusedTile) {
                        Modifier.pointerInput(stableKey, isFreeform, isFocusedTile) {
                            var startNorm: MultiViewWindowRect? = null
                            var accumDx = 0f
                            var accumDy = 0f
                            try {
                                detectDragGestures(
                                    onDragStart = {
                                        activeFreeformDragSlot = latestSlotIdx
                                        onFreeformBringToFront(latestSlotIdx)
                                        startNorm = latestFreeformRects[latestSlotIdx] ?: fallbackFreeformRect(latestSlotIdx)
                                        accumDx = 0f
                                        accumDy = 0f
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        val base = startNorm ?: return@detectDragGestures
                                        val cw = latestCanvasW.coerceAtLeast(1f)
                                        val ch = latestCanvasH.coerceAtLeast(1f)
                                        accumDx += dragAmount.x
                                        accumDy += dragAmount.y
                                        val raw = base.copy(
                                            x = (base.x + accumDx / cw).coerceIn(0f, (1f - base.width).coerceAtLeast(0f)),
                                            y = (base.y + accumDy / ch).coerceIn(0f, (1f - base.height).coerceAtLeast(0f)),
                                        ).sanitized()
                                        val others = latestFreeformRects.filterKeys { it != latestSlotIdx }.values.toList()
                                        val snapped = snapFreeformMove(raw, others, cw, ch)
                                        snapGuideX = snapped.verticalGuideX
                                        snapGuideY = snapped.horizontalGuideY
                                        onFreeformRectChange(latestSlotIdx, snapped.rect, false)
                                    },
                                    onDragEnd = {
                                        val finalRect = latestFreeformRects[latestSlotIdx]
                                        activeFreeformDragSlot = null
                                        snapGuideX = null
                                        snapGuideY = null
                                        if (finalRect != null) {
                                            onFreeformRectChange(latestSlotIdx, finalRect, true)
                                        }
                                    },
                                    onDragCancel = {
                                        activeFreeformDragSlot = null
                                        snapGuideX = null
                                        snapGuideY = null
                                    },
                                )
                            } finally {
                                if (activeFreeformDragSlot == latestSlotIdx) {
                                    activeFreeformDragSlot = null
                                }
                                snapGuideX = null
                                snapGuideY = null
                            }
                        }
                    } else {
                        Modifier
                    }

                    Box(modifier = Modifier.fillMaxSize()) {
                        tileContent(slotIdx, tile, isFreeform && !isFocusedTile, freeformMoveModifier)

                        // 自由窗口 8 方向隐形边缘/四角缩放热区（完全复用桌面窗口手感）
                        if (isFreeform && !isFocusedTile) {
                            FreeformResizeHandles(
                                slotIndex = slotIdx,
                                currentRectProvider = { latestFreeformRects[latestSlotIdx] ?: fallbackFreeformRect(latestSlotIdx) },
                                canvasSizeProvider = { latestCanvasW to latestCanvasH },
                                onResizeStart = {
                                    activeFreeformDragSlot = latestSlotIdx
                                    onFreeformBringToFront(latestSlotIdx)
                                },
                                onResizeUpdate = { rect ->
                                    onFreeformRectChange(latestSlotIdx, rect, false)
                                },
                                onResizeFinish = { rect ->
                                    activeFreeformDragSlot = null
                                    onFreeformRectChange(latestSlotIdx, rect, true)
                                },
                                onResizeCancel = {
                                    activeFreeformDragSlot = null
                                },
                            )
                        }
                    }
                }
            }
        }

        // 自由窗口拖动磁吸参考辅助线（极细青绿光丝，松手即消）
        if (isFreeform && !hasFocus) {
            snapGuideX?.let { gx ->
                Box(
                    modifier = Modifier
                        .offset { IntOffset((gx * canvasW).roundToInt(), 0) }
                        .width(1.dp)
                        .fillMaxHeight()
                        .zIndex(200f)
                        .background(AppleColors.Accent.copy(alpha = 0.72f)),
                )
            }
            snapGuideY?.let { gy ->
                Box(
                    modifier = Modifier
                        .offset { IntOffset(0, (gy * canvasH).roundToInt()) }
                        .height(1.dp)
                        .fillMaxWidth()
                        .zIndex(200f)
                        .background(AppleColors.Accent.copy(alpha = 0.72f)),
                )
            }
        }

        // 网格布局交互式分割线拖拽热区（精准覆盖 5dp 缝隙，不改变任何格位像素尺寸）
        if (!isFreeform && !hasFocus && geometry.splitHandles.isNotEmpty()) {
            for (handle in geometry.splitHandles) {
                key(handle.key) {
                    GridSplitDividerHandle(
                        spec = handle,
                        onDragActiveChange = { isDividerDragging = it },
                        onRatioChange = { ratio, persist -> onSplitRatioChange(handle.key, ratio, persist) },
                        onReset = { onSplitRatioReset(handle.key) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AnimatedTileFrame(
    targetRect: Rect,
    targetAlpha: Float,
    targetScale: Float,
    immediate: Boolean,
    zIndex: Float,
    hideWhenInvisible: Boolean,
    content: @Composable BoxScope.() -> Unit,
) {
    val density = LocalDensity.current
    val leftAnim = remember { Animatable(targetRect.left) }
    val topAnim = remember { Animatable(targetRect.top) }
    val widthAnim = remember { Animatable(targetRect.width.coerceAtLeast(1f)) }
    val heightAnim = remember { Animatable(targetRect.height.coerceAtLeast(1f)) }
    val alphaAnim = remember { Animatable(targetAlpha) }
    val scaleAnim = remember { Animatable(targetScale) }

    LaunchedEffect(targetRect, targetAlpha, targetScale, immediate) {
        val targetW = targetRect.width.coerceAtLeast(1f)
        val targetH = targetRect.height.coerceAtLeast(1f)
        if (immediate) {
            leftAnim.snapTo(targetRect.left)
            topAnim.snapTo(targetRect.top)
            widthAnim.snapTo(targetW)
            heightAnim.snapTo(targetH)
            alphaAnim.snapTo(targetAlpha)
            scaleAnim.snapTo(targetScale)
        } else {
            val geomSpec = tween<Float>(durationMillis = 220, easing = AppMotion.EaseOutFluid)
            val fadeSpec = tween<Float>(durationMillis = if (targetAlpha > 0.5f) 180 else 130, easing = AppMotion.EaseOutFluid)
            launch {
                if (abs(leftAnim.value - targetRect.left) > 0.5f) leftAnim.animateTo(targetRect.left, geomSpec)
                else leftAnim.snapTo(targetRect.left)
            }
            launch {
                if (abs(topAnim.value - targetRect.top) > 0.5f) topAnim.animateTo(targetRect.top, geomSpec)
                else topAnim.snapTo(targetRect.top)
            }
            launch {
                if (abs(widthAnim.value - targetW) > 0.5f) widthAnim.animateTo(targetW, geomSpec)
                else widthAnim.snapTo(targetW)
            }
            launch {
                if (abs(heightAnim.value - targetH) > 0.5f) heightAnim.animateTo(targetH, geomSpec)
                else heightAnim.snapTo(targetH)
            }
            launch {
                if (abs(alphaAnim.value - targetAlpha) > 0.01f) alphaAnim.animateTo(targetAlpha, fadeSpec)
                else alphaAnim.snapTo(targetAlpha)
            }
            launch {
                if (abs(scaleAnim.value - targetScale) > 0.002f) scaleAnim.animateTo(targetScale, geomSpec)
                else scaleAnim.snapTo(targetScale)
            }
        }
    }

    if (hideWhenInvisible && alphaAnim.value <= 0.02f) return

    val wDp = with(density) { widthAnim.value.coerceAtLeast(1f).toDp() }
    val hDp = with(density) { heightAnim.value.coerceAtLeast(1f).toDp() }

    Box(
        modifier = Modifier
            .zIndex(zIndex)
            .offset { IntOffset(leftAnim.value.roundToInt(), topAnim.value.roundToInt()) }
            .size(width = wDp, height = hDp)
            .graphicsLayer {
                alpha = alphaAnim.value
                val s = scaleAnim.value
                scaleX = s
                scaleY = s
            },
        content = content,
    )
}

@Composable
private fun GridSplitDividerHandle(
    spec: SplitHandleSpec,
    onDragActiveChange: (Boolean) -> Unit,
    onRatioChange: (Float, Boolean) -> Unit,
    onReset: () -> Unit,
) {
    val density = LocalDensity.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    val latestSpec by rememberUpdatedState(spec)
    val hitThicknessPx = with(density) { 11.dp.toPx() }
    val cursor = remember(spec.horizontalAxis) {
        PointerIcon(
            Cursor.getPredefinedCursor(
                if (spec.horizontalAxis) Cursor.E_RESIZE_CURSOR else Cursor.N_RESIZE_CURSOR,
            ),
        )
    }

    val boxModifier = if (spec.horizontalAxis) {
        val lenDp = with(density) { spec.lengthPx.coerceAtLeast(1f).toDp() }
        Modifier
            .offset { IntOffset((spec.xPx - hitThicknessPx / 2f).roundToInt(), spec.yPx.roundToInt()) }
            .size(width = 11.dp, height = lenDp)
    } else {
        val lenDp = with(density) { spec.lengthPx.coerceAtLeast(1f).toDp() }
        Modifier
            .offset { IntOffset(spec.xPx.roundToInt(), (spec.yPx - hitThicknessPx / 2f).roundToInt()) }
            .size(width = lenDp, height = 11.dp)
    }

    Box(
        modifier = boxModifier
            .zIndex(40f)
            .hoverable(interaction)
            .pointerHoverIcon(cursor)
            .pointerInput(spec.key) {
                detectTapGestures(onDoubleTap = { onReset() })
            }
            .pointerInput(spec.key) {
                var startRatio = 0.5f
                var accumPx = 0f
                try {
                    detectDragGestures(
                        onDragStart = {
                            dragging = true
                            onDragActiveChange(true)
                            startRatio = latestSpec.currentRatio
                            accumPx = 0f
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val s = latestSpec
                            val span = s.spanTotalPx.coerceAtLeast(1f)
                            accumPx += if (s.horizontalAxis) dragAmount.x else dragAmount.y
                            val next = (startRatio + accumPx / span).coerceIn(0.22f, 0.78f)
                            onRatioChange(next, false)
                        },
                        onDragEnd = {
                            val s = latestSpec
                            dragging = false
                            onDragActiveChange(false)
                            onRatioChange(s.currentRatio, true)
                        },
                        onDragCancel = {
                            dragging = false
                            onDragActiveChange(false)
                        },
                    )
                } finally {
                    if (dragging) {
                        dragging = false
                        onDragActiveChange(false)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (hovered || dragging) {
            val pillColor = if (dragging) AppleColors.Accent else Color.White.copy(alpha = 0.55f)
            Box(
                modifier = if (spec.horizontalAxis) {
                    Modifier
                        .width(if (dragging) 3.dp else 2.5.dp)
                        .height(44.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(pillColor)
                } else {
                    Modifier
                        .height(if (dragging) 3.dp else 2.5.dp)
                        .width(44.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(pillColor)
                },
            )
        }
    }
}

@Composable
private fun BoxScope.FreeformResizeHandles(
    slotIndex: Int,
    currentRectProvider: () -> MultiViewWindowRect,
    canvasSizeProvider: () -> Pair<Float, Float>,
    onResizeStart: () -> Unit,
    onResizeUpdate: (MultiViewWindowRect) -> Unit,
    onResizeFinish: (MultiViewWindowRect) -> Unit,
    onResizeCancel: () -> Unit,
) {
    val edgeThickness = 6.dp
    val cornerSize = 12.dp

    @Composable
    fun handle(edge: FreeformResizeEdge, modifier: Modifier) {
        val cursor = remember(edge) { PointerIcon(Cursor.getPredefinedCursor(edge.awtCursor)) }
        val latestRectProvider by rememberUpdatedState(currentRectProvider)
        val latestCanvasProvider by rememberUpdatedState(canvasSizeProvider)
        Box(
            modifier = modifier
                .pointerHoverIcon(cursor)
                .pointerInput(slotIndex, edge) {
                    var startRect: MultiViewWindowRect? = null
                    var accumX = 0f
                    var accumY = 0f
                    var lastRect: MultiViewWindowRect? = null
                    var active = false
                    try {
                        detectDragGestures(
                            onDragStart = {
                                active = true
                                onResizeStart()
                                startRect = latestRectProvider()
                                lastRect = startRect
                                accumX = 0f
                                accumY = 0f
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                val base = startRect ?: return@detectDragGestures
                                val (cwRaw, chRaw) = latestCanvasProvider()
                                val cw = cwRaw.coerceAtLeast(1f)
                                val ch = chRaw.coerceAtLeast(1f)
                                accumX += dragAmount.x
                                accumY += dragAmount.y
                                val dx = accumX / cw
                                val dy = accumY / ch

                                var left = base.x
                                var right = base.x + base.width
                                var top = base.y
                                var bottom = base.y + base.height

                                if (edge.dxLeft != 0) {
                                    left = (base.x + dx).coerceIn(0f, (right - MultiViewWindowRect.MIN_SIZE).coerceAtLeast(0f))
                                }
                                if (edge.dxRight != 0) {
                                    right = (base.x + base.width + dx).coerceIn((left + MultiViewWindowRect.MIN_SIZE).coerceAtMost(1f), 1f)
                                }
                                if (edge.dyTop != 0) {
                                    top = (base.y + dy).coerceIn(0f, (bottom - MultiViewWindowRect.MIN_SIZE).coerceAtLeast(0f))
                                }
                                if (edge.dyBottom != 0) {
                                    bottom = (base.y + base.height + dy).coerceIn((top + MultiViewWindowRect.MIN_SIZE).coerceAtMost(1f), 1f)
                                }
                                val next = base.copy(
                                    x = left,
                                    y = top,
                                    width = (right - left).coerceAtLeast(MultiViewWindowRect.MIN_SIZE),
                                    height = (bottom - top).coerceAtLeast(MultiViewWindowRect.MIN_SIZE),
                                ).sanitized()
                                lastRect = next
                                onResizeUpdate(next)
                            },
                            onDragEnd = {
                                active = false
                                val finished = lastRect ?: latestRectProvider()
                                onResizeFinish(finished)
                            },
                            onDragCancel = {
                                active = false
                                onResizeCancel()
                            },
                        )
                    } finally {
                        if (active) {
                            active = false
                            onResizeCancel()
                        }
                    }
                },
        )
    }

    // 4 条边
    handle(
        FreeformResizeEdge.TOP,
        Modifier.align(Alignment.TopCenter).fillMaxWidth().height(edgeThickness),
    )
    handle(
        FreeformResizeEdge.BOTTOM,
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(edgeThickness),
    )
    handle(
        FreeformResizeEdge.LEFT,
        Modifier.align(Alignment.CenterStart).fillMaxHeight().width(edgeThickness),
    )
    handle(
        FreeformResizeEdge.RIGHT,
        Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(edgeThickness),
    )
    // 4 个角（置后以获得更高命中优先级）
    handle(
        FreeformResizeEdge.TOP_LEFT,
        Modifier.align(Alignment.TopStart).size(cornerSize),
    )
    handle(
        FreeformResizeEdge.TOP_RIGHT,
        Modifier.align(Alignment.TopEnd).size(cornerSize),
    )
    handle(
        FreeformResizeEdge.BOTTOM_LEFT,
        Modifier.align(Alignment.BottomStart).size(cornerSize),
    )
    handle(
        FreeformResizeEdge.BOTTOM_RIGHT,
        Modifier.align(Alignment.BottomEnd).size(cornerSize),
    )
}
