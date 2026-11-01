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
import com.liverec.desktop.danmaku.DanmakuTrack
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
import com.liverec.desktop.translate.SubtitleBridge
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
    /** 字幕句。空表或 subtitleEnabled=false 时不画。 */
    subtitleCues: List<SubtitleBridge.Cue> = emptyList(),
    subtitleEnabled: Boolean = true,
    subtitleStyle: com.liverec.desktop.translate.SubtitleStyle = com.liverec.desktop.translate.SubtitleStyle.DEFAULT,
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

        // ---- 字幕层 ----
        // 放在弹幕之上：字幕是“读”的东西，被弹幕盖住就没意义了。
        // 也不受镜像/旋转影响，否则字会反过来。
        if (subtitleEnabled && subtitleCues.isNotEmpty() && widthPx > 0f) {
            val active = subtitleCues.firstOrNull {
                positionMillis >= it.startMillis && positionMillis < it.endMillis
            }
            if (active != null) {
                SubtitleOverlay(
                    cue = active,
                    widthPx = widthPx,
                    heightPx = heightPx,
                    style = subtitleStyle,
                )
            }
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
 * 字幕层。
 *
 * 与弹幕不同，字幕是“一句一句”的，不滚动、不占轨道，
 * 固定压在画面下部居中。比例与导出的 ASS 字幕保持一致。
 */
@Composable
private fun SubtitleOverlay(
    cue: SubtitleBridge.Cue,
    widthPx: Float,
    heightPx: Float,
    style: com.liverec.desktop.translate.SubtitleStyle = com.liverec.desktop.translate.SubtitleStyle.DEFAULT,
) {
    val density = LocalDensity.current
    val fontPx = (heightPx * style.fontHeightRatio).coerceIn(12f, 60f)
    val fontSp = with(density) { fontPx.toSp() }
    val textStyle = remember(fontSp, style.composeColor) {
        TextStyle(
            color = style.composeColor,
            fontSize = fontSp,
            fontWeight = FontWeight.SemiBold,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
    val textMeasurer = rememberTextMeasurer()

    // 双语时两行：原文在上、译文在下（与 `formatSrt` 一致）。
    val body = remember(cue, textStyle) {
        val lines = buildList {
            if (cue.source.isNotBlank()) add(cue.source.trim())
            if (cue.translation.isNotBlank()) add(cue.translation.trim())
        }
        if (lines.isEmpty()) null else textMeasurer.measure(lines.joinToString("\n"), textStyle)
    }

    Canvas(modifier = Modifier.fillMaxSize()) {
        val layout = body ?: return@Canvas
        val textWidth = layout.size.width.toFloat()
        val textHeight = layout.size.height.toFloat()
        val left = (widthPx - textWidth) / 2f
        // 底边距离：根据用户配置的位置偏移
        val bottom = heightPx - heightPx * style.bottomOffsetRatio
        val top = bottom - textHeight
        if (top < 0f) return@Canvas

        // 半透明衬底
        if (style.bgAlpha > 0f) {
            drawRoundRect(
                color = Color.Black.copy(alpha = style.bgAlpha),
                topLeft = Offset(left - fontPx * 0.4f, top - fontPx * 0.18f),
                size = Size(textWidth + fontPx * 0.8f, textHeight + fontPx * 0.36f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(fontPx * 0.3f),
            )
        }
        drawText(layout, topLeft = Offset(left, top))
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
    val areaHeight = (heightPx * areaRatio - topInsetPx).coerceAtLeast(laneHeight)
    val laneCount = DanmakuLayout.laneCountFor(areaHeight, laneHeight)
    val gapPx = fontPx * DanmakuLayout.GAP_EM

    // 文字排版只算一次。
    //
    // 这是整个播放器最容易被忽略的性能坑：每帧对每条可见弹幕调一次
    // `textMeasurer.measure()`，几十条就是几十次文字排版，单帧能干到 40ms 以上，
    // 直接超过 33ms 的帧间隔 —— 表现就是画面永远追不上时钟、进度条卡住不动。
    // 弹幕列表和字号不变时，排版结果可以一直复用。
    val prepared = remember(danmaku, widthPx, heightPx, fontPx, areaRatio, topInsetPx, emoteBitmaps) {
        val style = TextStyle(
            color = Color.White,
            fontSize = fontSp,
            fontWeight = FontWeight.Medium,
        )

        // 表情的宽度由图片本身的长宽比定：高度跟正文字号走，
        // 宽度按比例算。没取到图的那些在 splitSegments 里自动退回文字。
        val aspects = emoteBitmaps.mapValues { (_, bmp) ->
            if (bmp.height <= 0) 1f else bmp.width.toFloat() / bmp.height.toFloat()
        }

        // 分段与轨道分配交给 DanmakuTrack：它把每条弹幕切成
        // 「文字段 + 表情段」，并按真实总宽度避让轨道。
        val track = DanmakuTrack.build(
            source = danmaku,
            laneCount = laneCount,
            viewWidthPx = widthPx,
            textSizePx = fontPx,
            measure = { estimateTextWidth(it, fontPx) },
            emoteAspects = aspects,
        )

        // 文字段的排版只算一次（这是不能破的性能约束）。
        // 表情段不需要排版，直接拿图。
        val segmentLayouts = HashMap<Int, androidx.compose.ui.text.TextLayoutResult>()
        for (i in 0 until track.size) {
            for (s in 0 until track.segmentCountAt(i)) {
                val seg = track.segmentAt(i, s)
                if (seg is Segment.Text) {
                    segmentLayouts[track.segmentIndexAt(i, s)] =
                        textMeasurer.measure(seg.text, style)
                }
            }
        }

        PreparedDanmaku(track, segmentLayouts)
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

        val track = prepared.track
        var i = from
        while (i < track.size) {
            val at = track.timeAt(i)
            if (at > positionMillis) break
            val lane = track.laneAt(i)
            if (lane >= 0) {
                val elapsed = (positionMillis - at).coerceAtLeast(0L)
                val width = track.widthAt(i)
                val progress = elapsed.toFloat() / travel
                val x = widthPx - progress * (widthPx + width)
                val y = topInsetPx + lane * laneHeight

                if (y + laneHeight <= areaHeight + 1f) {
                    // 逐段画：文字段用已排版的 layout，表情段直接拿图。
                    // 一条弹幕可能是「文字+[大笑]+文字」，两种段要混着画。
                    for (s in 0 until track.segmentCountAt(i)) {
                        val segX = track.segmentXAt(i, s, x)
                        when (val seg = track.segmentAt(i, s)) {
                            is Segment.Text -> {
                                val layout = prepared.segmentLayouts[track.segmentIndexAt(i, s)]
                                if (layout != null) {
                                    // 描边用 Stroke 画一次，比四方向偏移画四次快得多
                                    drawText(
                                        textLayoutResult = layout,
                                        topLeft = Offset(segX, y),
                                        color = outlineColor,
                                        drawStyle = stroke,
                                    )
                                    drawText(
                                        textLayoutResult = layout,
                                        topLeft = Offset(segX, y),
                                        color = textColor,
                                    )
                                }
                            }

                            is Segment.Emote -> {
                                val bmp = emoteBitmaps[seg.url]
                                if (bmp != null) {
                                    // 表情图的高度跟正文字号走，宽度按图片自身长宽比。
                                    // 用 alpha 直接控制透明度，和文字段保持一致。
                                    val h = fontPx
                                    val w = seg.width
                                    drawImage(
                                        image = bmp,
                                        dstOffset = IntOffset(segX.roundToInt(), y.roundToInt()),
                                        dstSize = IntSize(w.roundToInt(), h.roundToInt()),
                                        alpha = alpha,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            i++
        }
    }
}

/**
 * 弹幕层的一次性排版结果，播放过程中直接复用。
 *
 * @param track 分段与轨道分配（已考虑表情图宽度）
 * @param segmentLayouts 文字段的排版结果，key 是全局分段下标。
 *   表情段不在这里 —— 它直接拿图画，不需要排版。
 */
private class PreparedDanmaku(
    val track: DanmakuTrack,
    val segmentLayouts: Map<Int, androidx.compose.ui.text.TextLayoutResult>,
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
