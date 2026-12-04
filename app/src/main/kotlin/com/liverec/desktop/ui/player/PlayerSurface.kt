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
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.isScrollingDanmaku
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.danmaku.DanmakuTrack
import com.liverec.desktop.danmaku.EmoteImages
import com.liverec.desktop.danmaku.Segment
import com.liverec.desktop.data.DanmakuStyleConfig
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
import kotlin.math.ceil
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
    danmakuOpacity: DanmakuOpacity = DanmakuOpacity.OPACITY_100,
    danmakuArea: DanmakuArea = DanmakuArea.FULL,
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
    /** 统一弹幕样式配置（非空时完全接管字号、不透明度、区域、速度与常规/SC 开关，与硬压制 1:1 对齐）。 */
    danmakuStyle: DanmakuStyleConfig? = null,
    sessionPlatform: PlatformId? = null,
) {
    BoxWithConstraints(
        modifier = modifier
            .background(Color.Black)
            .clipToBounds(),
    ) {
        val widthPx = if (constraints.hasBoundedWidth) constraints.maxWidth.toFloat() else 0f
        val heightPx = if (constraints.hasBoundedHeight) constraints.maxHeight.toFloat() else 0f

        val sourceWidth = frame?.width?.takeIf { it > 0 } ?: media.width
        val sourceHeight = frame?.height?.takeIf { it > 0 } ?: media.height
        val viewportRect = computeDanmakuViewportRect(
            containerWidthPx = widthPx,
            containerHeightPx = heightPx,
            videoWidth = sourceWidth,
            videoHeight = sourceHeight,
            resizeMode = resizeMode,
            rotation = rotation,
            zoom = zoom,
            mirror = mirror,
        )
        val effectiveStyle = remember(danmakuStyle, danmakuOpacity, danmakuArea) {
            (danmakuStyle ?: DanmakuStyleConfig(
                opacity = danmakuOpacity.alpha,
                areaRatio = danmakuArea.ratio,
            )).sanitized()
        }
        val textMeasurer = rememberTextMeasurer()

        // ---- 视频层 ----
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = if (mirror == PlaybackMirrorMode.MIRRORED) -zoom.scale else zoom.scale
                    scaleY = zoom.scale
                    rotationZ = rotation.degrees
                },
        ) {
            val bmp = frame ?: return@Canvas
            if (bmp.width <= 0 || bmp.height <= 0) return@Canvas

            val dest = videoFrameDestination(size.width, size.height, bmp.width, bmp.height, resizeMode)
            if (dest.isEmpty) return@Canvas

            clipRect(0f, 0f, size.width, size.height) {
                drawImage(image = bmp, dstOffset = dest.topLeft, dstSize = dest.size)
            }
        }

        // ---- 弹幕层（严格裁切并锚定至实际视频内容矩形 (dx, dy, dw, dh)，与烧录 1:1 等比一致）----
        if (danmakuEnabled && effectiveStyle.showNormal && danmaku.isNotEmpty() &&
            viewportRect.width > 0f && viewportRect.height > 0f
        ) {
            DanmakuLayer(
                danmaku = danmaku,
                positionMillis = positionMillis,
                viewportRect = viewportRect,
                style = effectiveStyle,
                textMeasurer = textMeasurer,
                topInsetPx = danmakuTopInset,
                emoteBitmaps = emoteBitmaps,
                sessionPlatform = sessionPlatform,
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
 * 所有几何度量（字号、顶边距、轨道数、描边宽度、滚动时长与透明度）均相对实际视频内容矩形
 * `(dx, dy, dw, dh)` 调用 [DanmakuLayout] 统一公式计算，保证预览所见与 ASS/Skia 硬压制 1:1 一致。
 */
@Composable
private fun DanmakuLayer(
    danmaku: List<DanmakuItem>,
    positionMillis: Long,
    viewportRect: Rect,
    style: DanmakuStyleConfig,
    textMeasurer: androidx.compose.ui.text.TextMeasurer,
    topInsetPx: Float,
    emoteBitmaps: Map<String, ImageBitmap>,
    sessionPlatform: PlatformId?,
) {
    val metrics = remember(viewportRect, style) {
        computeDanmakuMetrics(viewportRect, style)
    }
    val dx = viewportRect.left
    val dy = viewportRect.top
    val dw = viewportRect.width
    val dh = viewportRect.height
    if (dw <= 0f || dh <= 0f) return

    val density = LocalDensity.current
    val fontSp = with(density) { metrics.fontSizePx.toSp() }
    val effectiveTopMargin = maxOf(metrics.topMarginPx, topInsetPx.coerceAtLeast(0f))
    val effectiveLaneCount = remember(dh, metrics.laneHeightPx, style.areaRatio, effectiveTopMargin, metrics.laneCount) {
        if (effectiveTopMargin > metrics.topMarginPx + 0.01f) {
            DanmakuLayout.laneCountFor(
                videoHeightPx = dh,
                laneHeightPx = metrics.laneHeightPx,
                areaRatio = style.areaRatio,
                topMarginPx = effectiveTopMargin,
            )
        } else {
            metrics.laneCount
        }
    }
    val scrollingDanmaku = remember(danmaku, sessionPlatform) {
        danmaku.filter { it.isScrollingDanmaku(sessionPlatform) }
    }

    // 文本排版按「文本/字号/列表」单独记忆，渐进下载表情批次回推时直接复用已测宽的 TextLayoutResult，不重复全量排版。
    val measuredText = remember(scrollingDanmaku, dw, dh, metrics.fontSizePx) {
        val textStyle = TextStyle(
            color = Color.White,
            fontFamily = DesktopFontFamily,
            fontSize = fontSp,
            fontWeight = FontWeight.Medium,
        )
        val layoutsByText = HashMap<String, TextLayoutResult>()
        val measureExact: (String) -> Float = { text ->
            val layout = layoutsByText.getOrPut(text) { textMeasurer.measure(text, textStyle) }
            layout.size.width.toFloat()
        }
        val sampleLineHeight = layoutsByText.getOrPut("汉") { textMeasurer.measure("汉", textStyle) }
            .size.height.toFloat().coerceAtLeast(metrics.fontSizePx)

        // 先为纯文本/回退文字预测量，避免后续轨道构建重复触发排版
        scrollingDanmaku.forEach { item ->
            if (item.text.isNotEmpty()) measureExact(item.text)
        }
        MeasuredDanmakuText(layoutsByText, measureExact, sampleLineHeight)
    }

    val prepared = remember(
        measuredText,
        effectiveLaneCount,
        dw,
        metrics.fontSizePx,
        metrics.laneHeightPx,
        metrics.travelMillis,
        emoteBitmaps,
    ) {
        val aspects = EmoteImages.aspectsOfBitmaps(emoteBitmaps)
        val track = DanmakuTrack.build(
            source = scrollingDanmaku,
            laneCount = effectiveLaneCount,
            viewWidthPx = dw,
            textSizePx = metrics.fontSizePx,
            measure = measuredText.measureExact,
            emoteAspects = aspects,
            laneHeightPx = metrics.laneHeightPx,
            travelMillis = metrics.travelMillis,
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

    val opacityPaint = remember(metrics.fillAlpha) {
        if (metrics.fillAlpha < 1f) Paint().apply { alpha = metrics.fillAlpha } else null
    }
    Canvas(modifier = Modifier.fillMaxSize()) {
        val track = prepared.track
        val travel = track.travelMillis
        val windowStart = positionMillis - travel
        val stroke = Stroke(width = metrics.outlineWidthPx * 2f, join = StrokeJoin.Round)
        val layerPad = ceil(stroke.width + 2f)
        val outlineColor = Color.Black.copy(alpha = DanmakuLayout.OUTLINE_ALPHA_FACTOR)
        val originTopY = dy + effectiveTopMargin

        clipRect(
            left = viewportRect.left,
            top = viewportRect.top,
            right = viewportRect.right,
            bottom = viewportRect.bottom,
        ) {
            val canvas = drawContext.canvas
            track.forEachVisible(windowStart, positionMillis) { i ->
                val lane = track.laneAt(i)
                val laneSpan = track.laneSpanAt(i)
                if (lane !in 0 until effectiveLaneCount) return@forEachVisible
                val x = track.xAt(i, positionMillis, dx, dw)
                val y = originTopY + lane * metrics.laneHeightPx
                val bandHeight = laneSpan * metrics.laneHeightPx

                val itemColor = Color(DanmakuExport.rgbFor(track.items[i].kind) or (0xFF shl 24))
                val textY = y + DanmakuTrack.centeredOffsetInBand(bandHeight, prepared.lineHeightPx)
                // 与烧录的单条弹幕 sprite 一样，先合成描边、填充与表情，再一次性应用透明度。
                if (opacityPaint != null) {
                    val itemHeight = maxOf(bandHeight, prepared.lineHeightPx, track.heightAt(i))
                    val bounds = Rect(x - layerPad, y - layerPad, x + track.widthAt(i) + layerPad, y + itemHeight + layerPad)
                        .intersect(viewportRect)
                    if (bounds.isEmpty) return@forEachVisible
                    canvas.saveLayer(bounds, opacityPaint)
                }
                try {
                    // 文字复用排版，表情按轨道带垂直居中对齐。
                    for (s in 0 until track.segmentCountAt(i)) {
                        val segX = track.segmentXAt(i, s, x)
                        when (val seg = track.segmentAt(i, s)) {
                            is Segment.Text -> drawOutlinedDanmakuText(
                                prepared.layoutsByText[seg.text], Offset(segX, textY), itemColor, outlineColor, stroke,
                            )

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
                                        filterQuality = filterQuality,
                                    )
                                } else {
                                    drawOutlinedDanmakuText(
                                        prepared.layoutsByText[seg.fallbackText], Offset(segX, textY),
                                        itemColor, outlineColor, stroke,
                                    )
                                }
                            }
                        }
                    }
                } finally {
                    if (opacityPaint != null) canvas.restore()
                }
            }
        }
    }
}

private fun DrawScope.drawOutlinedDanmakuText(
    layout: TextLayoutResult?,
    topLeft: Offset,
    fillColor: Color,
    outlineColor: Color,
    stroke: Stroke,
) {
    if (layout == null) return
    drawText(layout, color = outlineColor, topLeft = topLeft, drawStyle = stroke)
    drawText(layout, color = fillColor, topLeft = topLeft)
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

/** 播放器弹幕视口（实际视频内容矩形）上的全部 1:1 渲染度量快照。 */
internal data class DanmakuViewportMetrics(
    val rect: Rect,
    val fontSizePx: Float,
    val laneHeightPx: Float,
    val topMarginPx: Float,
    val laneCount: Int,
    val outlineWidthPx: Float,
    val travelMillis: Long,
    val fillAlpha: Float,
    val strokeAlpha: Float,
    val emoteAlpha: Float,
)

/**
 * 计算播放器实际视频内容渲染矩形 `(dx, dy, dw, dh)`（严格匹配视频画幅比例、填充模式、旋转与缩放并裁剪至可视画布），
 * 供滚动弹幕与 SC 醒目留言严格限定在真实视频区域内渲染、杜绝越界黑边。
 */
internal fun computeDanmakuViewportRect(
    containerWidthPx: Float,
    containerHeightPx: Float,
    videoWidth: Int,
    videoHeight: Int,
    resizeMode: PlaybackResizeMode = PlaybackResizeMode.FIT,
    rotation: PlaybackRotation = PlaybackRotation.ROTATION_0,
    zoom: PlaybackZoomLevel = PlaybackZoomLevel.ZOOM_100,
    mirror: PlaybackMirrorMode = PlaybackMirrorMode.NORMAL,
): Rect {
    val cw = containerWidthPx
    val ch = containerHeightPx
    if (!cw.isFinite() || !ch.isFinite() || cw <= 0f || ch <= 0f) return Rect.Zero
    val viewport = Rect(0f, 0f, cw, ch)
    if (videoWidth <= 0 || videoHeight <= 0) return viewport

    // 与视频 Canvas 同步：先按未旋转的画布计算目标像素并裁切，再以画布中心缩放、镜像和旋转。
    val dest = videoFrameDestination(cw, ch, videoWidth, videoHeight, resizeMode)
    val local = Rect(dest.left.toFloat(), dest.top.toFloat(), dest.right.toFloat(), dest.bottom.toFloat())
        .intersect(viewport)
    if (local.isEmpty) return Rect.Zero

    val center = viewport.center
    val left = (local.left - center.x) * zoom.scale
    val right = (local.right - center.x) * zoom.scale
    val top = (local.top - center.y) * zoom.scale
    val bottom = (local.bottom - center.y) * zoom.scale
    val x0 = if (mirror == PlaybackMirrorMode.MIRRORED) -right else left
    val x1 = if (mirror == PlaybackMirrorMode.MIRRORED) -left else right
    val transformed = when (rotation) {
        PlaybackRotation.ROTATION_0 -> Rect(x0, top, x1, bottom)
        PlaybackRotation.ROTATION_90 -> Rect(-bottom, x0, -top, x1)
        PlaybackRotation.ROTATION_180 -> Rect(-x1, -bottom, -x0, -top)
        PlaybackRotation.ROTATION_270 -> Rect(top, -x1, bottom, -x0)
    }
    return transformed.translate(center).intersect(viewport)
}

/**
 * 基于真实视频内容矩形 [viewportRect] 与 [style] 计算与硬压制 1:1 等比一致的全部弹幕度量参数。
 */
internal fun computeDanmakuMetrics(
    viewportRect: Rect,
    style: DanmakuStyleConfig,
): DanmakuViewportMetrics {
    val safeStyle = style.sanitized()
    val dh = viewportRect.height.coerceAtLeast(0f)
    val fontSizePx = DanmakuLayout.fontSizeFor(dh, safeStyle.fontScale)
    val laneHeightPx = fontSizePx * DanmakuLayout.LANE_SPACING
    val topMarginPx = DanmakuLayout.topMarginFor(fontSizePx)
    val laneCount = DanmakuLayout.laneCountFor(
        videoHeightPx = dh,
        laneHeightPx = laneHeightPx,
        areaRatio = safeStyle.areaRatio,
        topMarginPx = topMarginPx,
    )
    val outlineWidthPx = DanmakuLayout.outlineWidthFor(fontSizePx)
    val travelMillis = DanmakuLayout.travelMillisFor(safeStyle.speedFactor)
    return DanmakuViewportMetrics(
        rect = viewportRect,
        fontSizePx = fontSizePx,
        laneHeightPx = laneHeightPx,
        topMarginPx = topMarginPx,
        laneCount = laneCount,
        outlineWidthPx = outlineWidthPx,
        travelMillis = travelMillis,
        fillAlpha = safeStyle.opacity,
        strokeAlpha = safeStyle.opacity * DanmakuLayout.OUTLINE_ALPHA_FACTOR,
        emoteAlpha = safeStyle.opacity,
    )
}

/** 按画面比例、旋转与缩放算出视频实际渲染矩形（裁剪到容器可视区），供 SC 与字幕叠加定位复用。 */
internal fun fitVideoRect(
    boxWidth: Float,
    boxHeight: Float,
    videoWidth: Int,
    videoHeight: Int,
    resizeMode: PlaybackResizeMode = PlaybackResizeMode.FIT,
    rotation: PlaybackRotation = PlaybackRotation.ROTATION_0,
    zoom: PlaybackZoomLevel = PlaybackZoomLevel.ZOOM_100,
): Rect = computeDanmakuViewportRect(boxWidth, boxHeight, videoWidth, videoHeight, resizeMode, rotation, zoom)

/** 视频 Canvas 在应用图层变换前实际绘制的整数像素目标矩形。 */
private fun videoFrameDestination(
    boxWidth: Float,
    boxHeight: Float,
    videoWidth: Int,
    videoHeight: Int,
    resizeMode: PlaybackResizeMode,
): IntRect {
    val scale = when (resizeMode) {
        PlaybackResizeMode.FIT -> min(boxWidth / videoWidth, boxHeight / videoHeight)
        PlaybackResizeMode.ZOOM -> max(boxWidth / videoWidth, boxHeight / videoHeight)
        PlaybackResizeMode.FILL -> return IntRect(0, 0, boxWidth.roundToInt(), boxHeight.roundToInt())
    }
    val width = videoWidth * scale
    val height = videoHeight * scale
    val left = ((boxWidth - width) / 2f).roundToInt()
    val top = ((boxHeight - height) / 2f).roundToInt()
    return IntRect(left, top, left + width.roundToInt(), top + height.roundToInt())
}
