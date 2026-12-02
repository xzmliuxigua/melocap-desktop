package com.liverec.desktop.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.danmaku.DanmakuTrack
import com.liverec.desktop.danmaku.EmoteImages
import com.liverec.desktop.danmaku.Segment
import com.liverec.desktop.player.DanmakuArea
import com.liverec.desktop.player.DanmakuOpacity
import com.liverec.desktop.player.MediaInfo
import com.liverec.desktop.player.PlaybackMirrorMode
import com.liverec.desktop.player.PlaybackNightFilter
import com.liverec.desktop.player.PlaybackResizeMode
import com.liverec.desktop.player.PlaybackRotation
import com.liverec.desktop.player.PlaybackWarmFilter
import com.liverec.desktop.player.PlaybackZoomLevel
import com.liverec.desktop.ui.theme.DesktopFontFamily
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
    /** 弹幕表情图：url -> 位图。空表时所有弹幕都按纯文字画。 */
    emoteBitmaps: Map<String, ImageBitmap> = emptyMap(),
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
                emoteBitmaps = emoteBitmaps,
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
    emoteBitmaps: Map<String, ImageBitmap>,
) {
    val density = LocalDensity.current
    val fontSp = with(density) { fontPx.toSp() }
    val laneHeight = fontPx * DanmakuLayout.LANE_SPACING
    val maxBottomY = danmakuVisibleBottomY(heightPx, areaRatio, topInsetPx, laneHeight)
    val areaHeight = (maxBottomY - topInsetPx).coerceAtLeast(laneHeight)
    val laneCount = DanmakuLayout.laneCountFor(areaHeight, laneHeight)
    val gapPx = fontPx * DanmakuLayout.GAP_EM
    val scrollingDanmaku = remember(danmaku) {
        danmaku.filter { it.kind != DanmakuKind.SUPER_CHAT }
    }

    // 文本排版按「文本/字号/列表」单独记忆，渐进下载表情批次回推时直接复用已测宽的 TextLayoutResult，不重复全量排版。
    val measuredText = remember(scrollingDanmaku, widthPx, heightPx, fontPx) {
        val style = TextStyle(
            color = Color.White,
            fontFamily = DesktopFontFamily,
            fontSize = fontSp,
            fontWeight = FontWeight.Medium,
        )
        val layoutsByText = HashMap<String, TextLayoutResult>()
        val measureExact: (String) -> Float = { text ->
            val layout = layoutsByText.getOrPut(text) { textMeasurer.measure(text, style) }
            layout.size.width.toFloat()
        }
        val sampleLineHeight = layoutsByText.getOrPut("汉") { textMeasurer.measure("汉", style) }
            .size.height.toFloat().coerceAtLeast(fontPx)

        // 先为纯文本/回退文字预测量，避免后续轨道构建重复触发排版
        scrollingDanmaku.forEach { item ->
            if (item.text.isNotEmpty()) measureExact(item.text)
        }
        MeasuredDanmakuText(layoutsByText, measureExact, sampleLineHeight)
    }

    val prepared = remember(measuredText, laneCount, widthPx, fontPx, emoteBitmaps) {
        val aspects = EmoteImages.aspectsOfBitmaps(emoteBitmaps)
        val track = DanmakuTrack.build(
            source = scrollingDanmaku,
            laneCount = laneCount,
            viewWidthPx = widthPx,
            textSizePx = fontPx,
            measure = measuredText.measureExact,
            emoteAspects = aspects,
            laneHeightPx = laneHeight,
        )
        PreparedDanmaku(track, measuredText.layoutsByText, measuredText.lineHeightPx)
    }

    LaunchedEffect(prepared.track) {
        if (prepared.track.emoteStats.itemCount > 0) {
            AppLog.i(
                "PlayerSurface",
                "表情诊断（预览）：${prepared.track.emoteStats.report(emoteBitmaps.size)}",
            )
        }
    }

    Canvas(modifier = Modifier.fillMaxSize()) {
        val travel = DanmakuLayout.TRAVEL_MILLIS
        val windowStart = positionMillis - travel
        val track = prepared.track
        val outline = fontPx * DanmakuLayout.OUTLINE_SPACING
        val stroke = Stroke(width = outline * 2f)
        val outlineColor = Color.Black.copy(alpha = alpha * 0.85f)

        track.forEachVisible(windowStart, positionMillis) { i ->
            val at = track.timeAt(i)
            val lane = track.laneAt(i)
            val laneSpan = track.laneSpanAt(i)
            val elapsed = (positionMillis - at).coerceAtLeast(0L)
            val width = track.widthAt(i)
            val progress = elapsed.toFloat() / travel
            val x = widthPx - progress * (widthPx + width)
            val y = topInsetPx + lane * laneHeight
            val bandHeight = laneSpan * laneHeight

            if (isDanmakuLaneVisible(lane, topInsetPx, laneHeight, maxBottomY, laneSpan)) {
                val itemColor = Color(DanmakuExport.rgbFor(track.items[i].kind) or (0xFF shl 24)).copy(alpha = alpha)
                val textY = y + DanmakuTrack.centeredOffsetInBand(bandHeight, prepared.lineHeightPx)
                // 逐段画：文字段用已排版的 layout，表情段按 DanmakuTrack 统一放大后的宽高绘制。
                // 一条弹幕可能是「文字+[大笑]+文字」或「大表情 + (xN)」，按轨道带垂直居中对齐。
                for (s in 0 until track.segmentCountAt(i)) {
                    val segX = track.segmentXAt(i, s, x)
                    when (val seg = track.segmentAt(i, s)) {
                        is Segment.Text -> {
                            val layout = prepared.layoutsByText[seg.text]
                            if (layout != null) {
                                // 描边用 Stroke 画一次，比四方向偏移画四次快得多
                                drawText(
                                    textLayoutResult = layout,
                                    topLeft = Offset(segX, textY),
                                    color = outlineColor,
                                    drawStyle = stroke,
                                )
                                drawText(
                                    textLayoutResult = layout,
                                    topLeft = Offset(segX, textY),
                                    color = itemColor,
                                )
                            }
                        }

                        is Segment.Emote -> {
                            val bmp = emoteBitmaps[seg.url]
                            if (bmp != null) {
                                val emoteTopF = y + DanmakuTrack.centeredOffsetInBand(bandHeight, seg.height)
                                val w = seg.width.roundToInt().coerceAtLeast(1)
                                val h = seg.height.roundToInt().coerceAtLeast(1)
                                val filterQuality = if (bmp.width > w * 2f || bmp.height > h * 2f) {
                                    FilterQuality.Medium
                                } else {
                                    FilterQuality.High
                                }
                                drawImage(
                                    image = bmp,
                                    dstOffset = IntOffset(segX.roundToInt(), emoteTopF.roundToInt()),
                                    dstSize = IntSize(w, h),
                                    alpha = alpha,
                                    filterQuality = filterQuality,
                                )
                            } else {
                                val fallbackLayout = prepared.layoutsByText[seg.fallbackText]
                                if (fallbackLayout != null) {
                                    drawText(
                                        textLayoutResult = fallbackLayout,
                                        topLeft = Offset(segX, textY),
                                        color = outlineColor,
                                        drawStyle = stroke,
                                    )
                                    drawText(
                                        textLayoutResult = fallbackLayout,
                                        topLeft = Offset(segX, textY),
                                        color = itemColor,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 弹幕层的一次性排版结果，播放过程中直接复用。
 *
 * @param track 分段与轨道分配（已用真实测宽与表情图宽高比对齐）
 * @param layoutsByText 按文本内容去重的排版结果缓存
 * @param lineHeightPx 文字行高，用于让表情图与文字视觉垂直居中
 */
private class MeasuredDanmakuText(
    val layoutsByText: MutableMap<String, TextLayoutResult>,
    val measureExact: (String) -> Float,
    val lineHeightPx: Float,
)

private class PreparedDanmaku(
    val track: DanmakuTrack,
    val layoutsByText: Map<String, TextLayoutResult>,
    val lineHeightPx: Float,
)

internal fun danmakuVisibleBottomY(
    heightPx: Float,
    areaRatio: Float,
    topInsetPx: Float,
    laneHeight: Float,
): Float = (topInsetPx + (heightPx * areaRatio - topInsetPx).coerceAtLeast(laneHeight))
    .coerceAtMost(heightPx)

internal fun isDanmakuLaneVisible(
    lane: Int,
    topInsetPx: Float,
    laneHeight: Float,
    maxBottomY: Float,
    laneSpan: Int = 1,
): Boolean = topInsetPx + (lane + laneSpan.coerceAtLeast(1)) * laneHeight <= maxBottomY + 1f

/** 按画面比例、旋转与缩放算出视频实际渲染矩形（裁剪到容器可视区），供 SC 与字幕叠加定位复用。 */
internal fun fitVideoRect(
    boxWidth: Float,
    boxHeight: Float,
    videoWidth: Int,
    videoHeight: Int,
    resizeMode: PlaybackResizeMode = PlaybackResizeMode.FIT,
    rotation: PlaybackRotation = PlaybackRotation.ROTATION_0,
    zoom: PlaybackZoomLevel = PlaybackZoomLevel.ZOOM_100,
): Rect {
    if (boxWidth <= 0f || boxHeight <= 0f) return Rect.Zero
    if (videoWidth <= 0 || videoHeight <= 0) return Rect(0f, 0f, boxWidth, boxHeight)
    val rotated = rotation == PlaybackRotation.ROTATION_90 || rotation == PlaybackRotation.ROTATION_270
    val vw = (if (rotated) videoHeight else videoWidth).toFloat()
    val vh = (if (rotated) videoWidth else videoHeight).toFloat()
    val (rw, rh) = when (resizeMode) {
        PlaybackResizeMode.FIT -> {
            val s = min(boxWidth / vw, boxHeight / vh) * zoom.scale
            vw * s to vh * s
        }
        PlaybackResizeMode.ZOOM -> {
            val s = max(boxWidth / vw, boxHeight / vh) * zoom.scale
            vw * s to vh * s
        }
        PlaybackResizeMode.FILL -> (boxWidth * zoom.scale) to (boxHeight * zoom.scale)
    }
    val left = ((boxWidth - rw) / 2f).coerceIn(0f, boxWidth)
    val top = ((boxHeight - rh) / 2f).coerceIn(0f, boxHeight)
    val right = ((boxWidth + rw) / 2f).coerceIn(left, boxWidth)
    val bottom = ((boxHeight + rh) / 2f).coerceIn(top, boxHeight)
    return Rect(left, top, right, bottom)
}
