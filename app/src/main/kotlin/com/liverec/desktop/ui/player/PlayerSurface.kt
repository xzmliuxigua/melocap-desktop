package com.liverec.desktop.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.player.DanmakuArea
import com.liverec.desktop.player.DanmakuOpacity
import com.liverec.desktop.player.MediaInfo
import com.liverec.desktop.player.PlaybackMirrorMode
import com.liverec.desktop.player.PlaybackNightFilter
import com.liverec.desktop.player.PlaybackResizeMode
import com.liverec.desktop.player.PlaybackRotation
import com.liverec.desktop.player.PlaybackWarmFilter
import com.liverec.desktop.player.PlaybackZoomLevel
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 播放画面 + 弹幕叠加层。
 *
 * ## 层次顺序（从下往上）
 *
 * 1. 黑底
 * 2. 视频帧（受镜像/旋转/缩放变换影响）
 * 3. 弹幕（**不受**变换影响）
 * 4. 暗光/暖光滤镜（盖在全部内容上）
 *
 * 弹幕必须放在变换之外：镜像画面时如果弹幕跟着翻，文字会变成反向的鬼画符。
 * 移动端也是这么分层的。
 *
 * ## 弹幕轨道为什么预计算
 *
 * 一场直播动辄几千条弹幕，每帧重排一次轨道 = 每秒 30 次 O(n) 扫描，
 * 会把主线程吃满。所以轨道分配在「弹幕列表 / 画布尺寸 / 字号」变化时才重算一次，
 * 播放过程中只做二分查找取可见窗口。
 */
@Composable
fun PlayerSurface(
    frame: ImageBitmap?,
    media: MediaInfo,
    positionMillis: Long,
    danmaku: List<DanmakuItem>,
    danmakuEnabled: Boolean,
    danmakuOpacity: DanmakuOpacity,
    danmakuArea: DanmakuArea,
    mirror: PlaybackMirrorMode,
    rotation: PlaybackRotation,
    zoom: PlaybackZoomLevel,
    nightFilter: PlaybackNightFilter,
    warmFilter: PlaybackWarmFilter,
    resizeMode: PlaybackResizeMode,
    modifier: Modifier = Modifier,
    /** 弹幕顶部留白（px）。控制栏可见时把弹幕往下压，避免压住标题。 */
    danmakuTopInset: Float = 0f,
) {
    BoxWithConstraints(
        modifier = modifier
            .background(Color.Black)
            .clipToBounds(),
    ) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }

        // 字号跟着画面高度走，和导出的 ASS 字幕保持同一套比例
        val fontPx = DanmakuLayout.fontSizeFor(heightPx.roundToInt()).toFloat()
        val textMeasurer = rememberTextMeasurer()

        // ---- 视频层 ----
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = if (mirror == PlaybackMirrorMode.MIRRORED) -1f else 1f
                    scaleY = 1f
                    rotationZ = rotation.degrees
                    val extra = zoom.scale
                    if (extra != 1f) {
                        scaleX *= extra
                        scaleY *= extra
                    }
                },
        ) {
            val bmp = frame ?: return@Canvas
            if (bmp.width <= 0 || bmp.height <= 0) return@Canvas

            val vw = bmp.width.toFloat()
            val vh = bmp.height.toFloat()
            val cw = size.width
            val ch = size.height

            val (dw, dh) = when (resizeMode) {
                PlaybackResizeMode.FIT -> {
                    val s = min(cw / vw, ch / vh)
                    vw * s to vh * s
                }

                PlaybackResizeMode.ZOOM -> {
                    val s = max(cw / vw, ch / vh)
                    vw * s to vh * s
                }

                PlaybackResizeMode.FILL -> cw to ch
            }

            val dx = (cw - dw) / 2f
            val dy = (ch - dh) / 2f

            clipRect(0f, 0f, cw, ch) {
                drawImage(
                    image = bmp,
                    dstOffset = IntOffset(dx.roundToInt(), dy.roundToInt()),
                    dstSize = IntSize(dw.roundToInt(), dh.roundToInt()),
                )
            }
        }

        // ---- 弹幕层 ----
        if (danmakuEnabled && danmaku.isNotEmpty() && widthPx > 0f) {
            DanmakuLayer(
                danmaku = danmaku,
                positionMillis = positionMillis,
                widthPx = widthPx,
                heightPx = heightPx,
                fontPx = fontPx,
                areaRatio = danmakuArea.ratio,
                alpha = danmakuOpacity.alpha,
                textMeasurer = textMeasurer,
                topInsetPx = danmakuTopInset,
            )
        }

        // ---- 滤镜层 ----
        if (nightFilter.isActive || warmFilter.isActive) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (nightFilter.isActive) {
                    drawRect(color = Color.Black.copy(alpha = nightFilter.dimAlpha))
                }
                if (warmFilter.isActive) {
                    // 琥珀色叠加 + 正片叠底观感：直接盖一层暖色半透明即可，
                    // 真正的色彩矩阵在 Compose Canvas 里没有便宜的实现，视觉差异极小
                    drawRect(color = Color(0xFFFFB74D).copy(alpha = warmFilter.warmAlpha))
                }
            }
        }
    }
}

/**
 * 弹幕滚动层。
 *
 * 位置公式与 `DanmakuExport.toAss` 的 `\move` 完全一致：
 * 从画面右边缘出发，[DanmakuLayout.TRAVEL_MILLIS] 毫秒后整条滑出左边缘。
 * 这样预览里看到的位置，和导出字幕烧进视频后的位置是对得上的。
 */
@Composable
private fun DanmakuLayer(
    danmaku: List<DanmakuItem>,
    positionMillis: Long,
    widthPx: Float,
    heightPx: Float,
    fontPx: Float,
    areaRatio: Float,
    alpha: Float,
    textMeasurer: androidx.compose.ui.text.TextMeasurer,
    topInsetPx: Float,
) {
    val density = LocalDensity.current
    val fontSp = with(density) { fontPx.toSp() }
    val laneHeight = fontPx * DanmakuLayout.LANE_SPACING
    val areaHeight = (heightPx * areaRatio - topInsetPx).coerceAtLeast(laneHeight)
    val laneCount = DanmakuLayout.laneCountFor(areaHeight, laneHeight)
    val gapPx = fontPx * DanmakuLayout.GAP_EM

    // 文字排版只算一次。
    //
    // 这是整个播放器最容易被忽略的性能坑：每帧对每条可见弹幕调一次
    // `textMeasurer.measure()`，几十条就是几十次文字排版，单帧能干到 40ms 以上，
    // 直接超过 33ms 的帧间隔 —— 表现就是画面永远追不上时钟、进度条卡住不动。
    // 弹幕列表和字号不变时，排版结果可以一直复用。
    val prepared = remember(danmaku, widthPx, heightPx, fontPx, areaRatio, topInsetPx) {
        val style = TextStyle(
            color = Color.White,
            fontSize = fontSp,
            fontWeight = FontWeight.Medium,
        )
        val widths = FloatArray(danmaku.size) { estimateTextWidth(danmaku[it].text, fontPx) }
        val times = LongArray(danmaku.size) { danmaku[it].atMillis }
        val lanes = DanmakuLayout.assignLanes(times, widths, laneCount, widthPx, gapPx)
        val layouts = ArrayList<androidx.compose.ui.text.TextLayoutResult>(danmaku.size)
        danmaku.forEach { layouts.add(textMeasurer.measure(it.text, style)) }
        PreparedDanmaku(widths, lanes, layouts)
    }

    Canvas(modifier = Modifier.fillMaxSize()) {
        val travel = DanmakuLayout.TRAVEL_MILLIS
        val windowStart = positionMillis - travel
        val from = firstIndexAtOrAfter(danmaku, windowStart)
        if (from < 0) return@Canvas

        val outline = fontPx * DanmakuLayout.OUTLINE_SPACING
        val stroke = Stroke(width = outline * 2f)
        val outlineColor = Color.Black.copy(alpha = alpha * 0.85f)
        val textColor = Color.White.copy(alpha = alpha)

        var i = from
        while (i < danmaku.size) {
            val item = danmaku[i]
            if (item.atMillis > positionMillis) break
            val lane = prepared.lanes.getOrElse(i) { DanmakuLayout.NO_LANE }
            if (lane >= 0) {
                val elapsed = (positionMillis - item.atMillis).coerceAtLeast(0L)
                val width = prepared.widths.getOrElse(i) { 0f }
                val progress = elapsed.toFloat() / travel
                val x = widthPx - progress * (widthPx + width)
                val y = topInsetPx + lane * laneHeight

                if (y + laneHeight <= areaHeight + 1f) {
                    val layout = prepared.layouts.getOrNull(i)
                    if (layout != null) {
                        // 描边用 Stroke 画一次，比四方向偏移画四次快得多
                        drawText(
                            textLayoutResult = layout,
                            topLeft = Offset(x, y),
                            color = outlineColor,
                            drawStyle = stroke,
                        )
                        drawText(
                            textLayoutResult = layout,
                            topLeft = Offset(x, y),
                            color = textColor,
                        )
                    }
                }
            }
            i++
        }
    }
}

/** 弹幕层的一次性排版结果，播放过程中直接复用。 */
private class PreparedDanmaku(
    val widths: FloatArray,
    val lanes: IntArray,
    val layouts: List<androidx.compose.ui.text.TextLayoutResult>,
)

/**
 * 估文字宽度。
 *
 * 不用 `TextMeasurer` 逐条测量：几千条弹幕各测一次要几百毫秒，
 * 而这里只用来做轨道避让，误差 ±10% 完全不影响观感。
 * 中日韩字符按 1 个字宽，其余按 0.55 字宽——和 `DanmakuExport` 的估算口径一致。
 */
private fun estimateTextWidth(text: String, fontPx: Float): Float {
    var units = 0f
    for (ch in text) {
        units += if (ch.code in 0x2E80..0x9FFF || ch.code in 0xFF00..0xFFEF) 1.0f else 0.55f
    }
    return units * fontPx
}

/** 二分找第一条 `atMillis >= target` 的弹幕下标。 */
private fun firstIndexAtOrAfter(list: List<DanmakuItem>, target: Long): Int {
    var low = 0
    var high = list.size - 1
    var result = list.size
    while (low <= high) {
        val mid = (low + high) ushr 1
        if (list[mid].atMillis >= target) {
            result = mid
            high = mid - 1
        } else {
            low = mid + 1
        }
    }
    return if (result >= list.size) -1 else result
}
