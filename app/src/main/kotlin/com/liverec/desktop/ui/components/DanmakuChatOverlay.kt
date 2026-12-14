package com.liverec.desktop.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.liverec.desktop.danmaku.ChatBodyLine
import com.liverec.desktop.danmaku.ChatBodyRun
import com.liverec.desktop.danmaku.DanmakuChatLayout
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.GiftMeta
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.ui.theme.DesktopFontFamily
import kotlin.math.roundToInt

private const val CHAT_CACHE_CAPACITY = 256

private val SAMPLE_CHAT_PREVIEW_ITEMS: List<DanmakuItem> = listOf(
    DanmakuItem(atMillis = 1_000L, text = "这波操作太秀了哈哈哈哈", user = "草莓汽水", uid = 1001L),
    DanmakuItem(
        atMillis = 1_600L,
        text = "小花花×3",
        user = "海风舰长",
        uid = 2002L,
        kind = DanmakuKind.GIFT,
        gift = GiftMeta(
            sourcePlatform = PlatformId.BILIBILI.key,
            giftName = "小花花",
            count = 3,
            coinType = "gold",
            totalCoin = 3_000,
        ),
        price = 3,
    ),
    DanmakuItem(atMillis = 2_200L, text = "拖框挪位置、拽边角调大小，预览和成片 1:1 一致", user = "夜宵选手", uid = 3003L),
    DanmakuItem(atMillis = 2_800L, text = "666666 前排围观！", user = "午后红茶", uid = 4004L),
)

private data class MeasuredChatEntry(
    val userLayout: TextLayoutResult?,
    val userColor: Color,
    val pureBodyLayout: TextLayoutResult?,
    val richBodyLines: List<ChatBodyLine>,
    val richBodyLayouts: Map<String, TextLayoutResult>,
    val isGift: Boolean,
    val giftBgColor: Color,
    val giftAccentColor: Color,
    val totalHeightPx: Float,
    val padXPx: Float,
    val padYPx: Float,
)

/**
 * 画面右侧透明悬浮聊天流弹幕叠层（播放器与剪辑预览共用同一实现）。
 *
 * - 约定 [playheadMsProvider] 返回**已扣除 `style.offsetMillis` 后的有效媒体时间戳**；
 * - 无厚重黑底框，使用粗描边保证亮/暗场景下用户名与正文清晰可读；
 * - 礼物与大航海直接高亮内联，醒目留言（SC）由左下角独立卡片栈承载；
 * - 顶部渐变使用 `Offscreen` 图层 + `BlendMode.DstIn` 一次性混透，绝不重影发黑。
 */
@Composable
fun DanmakuChatOverlay(
    items: List<DanmakuItem>,
    playheadMsProvider: () -> Long,
    viewportRect: Rect,
    style: DanmakuStyleConfig,
    emoteBitmaps: Map<String, ImageBitmap> = emptyMap(),
    sessionPlatform: PlatformId? = null,
    includeGifts: Boolean = true,
    showSampleWhenEmpty: Boolean = false,
    modifier: Modifier = Modifier,
) {
    if (viewportRect.width <= 1f || viewportRect.height <= 1f) return
    val cleanStyle = remember(style) { style.sanitized() }
    val sortedItems = remember(items, cleanStyle.showNormal, includeGifts, sessionPlatform) {
        DanmakuChatLayout.prepareChatStreamItems(
            items = items,
            includeNormal = cleanStyle.showNormal,
            includeGifts = includeGifts,
            sessionPlatform = sessionPlatform,
        )
    }
    if (sortedItems.isEmpty() && !showSampleWhenEmpty) return

    val metrics = remember(viewportRect, cleanStyle) {
        DanmakuChatLayout.metricsFor(
            videoLeft = viewportRect.left,
            videoTop = viewportRect.top,
            videoWidth = viewportRect.width,
            videoHeight = viewportRect.height,
            style = cleanStyle,
        )
    }

    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val userFontSp = with(density) { metrics.userFontSizePx.toSp() }
    val bodyFontSp = with(density) { metrics.messageFontSizePx.toSp() }

    val userTextStyle = remember(userFontSp) {
        TextStyle(
            color = Color.White,
            fontFamily = DesktopFontFamily,
            fontSize = userFontSp,
            fontWeight = FontWeight.SemiBold,
        )
    }
    val bodyTextStyle = remember(bodyFontSp) {
        TextStyle(
            color = Color.White,
            fontFamily = DesktopFontFamily,
            fontSize = bodyFontSp,
            fontWeight = FontWeight.Bold,
        )
    }
    val userOutlineStroke = remember(metrics.outlineWidthPx) {
        Stroke(width = (metrics.outlineWidthPx * 1.55f).coerceAtLeast(1.6f), join = StrokeJoin.Round)
    }
    val bodyOutlineStroke = remember(metrics.outlineWidthPx) {
        Stroke(width = (metrics.outlineWidthPx * 2.0f).coerceAtLeast(2.0f), join = StrokeJoin.Round)
    }
    val outlineColor = remember { Color.Black.copy(alpha = 0.88f) }

    val outlineBleed = remember(metrics.outlineWidthPx) {
        (metrics.outlineWidthPx * 1.5f).coerceAtLeast(4f)
    }

    val entryCache = remember(
        metrics.columnWidth,
        metrics.messageFontSizePx,
        metrics.showUser,
        metrics.lineGapPx,
        userTextStyle,
        bodyTextStyle,
        emoteBitmaps,
        sessionPlatform,
    ) {
        object : LinkedHashMap<DanmakuItem, MeasuredChatEntry>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<DanmakuItem, MeasuredChatEntry>?): Boolean =
                size > CHAT_CACHE_CAPACITY
        }
    }
    val bodyLineHeightPx = remember(bodyTextStyle, textMeasurer, metrics.messageFontSizePx) {
        textMeasurer.measure("汉", bodyTextStyle).size.height.toFloat().coerceAtLeast(metrics.messageFontSizePx)
    }

    fun measureChatEntry(item: DanmakuItem): MeasuredChatEntry {
        entryCache[item]?.let { return it }
        val isGift = DanmakuChatLayout.isGiftOrMemberEvent(item, sessionPlatform)
        val giftDisplay = if (isGift) DanmakuChatLayout.resolveGiftDisplay(item) else null
        val padX = if (isGift) (metrics.messageFontSizePx * 0.42f).coerceAtLeast(4f) else 0f
        val padY = if (isGift) (metrics.messageFontSizePx * 0.24f).coerceAtLeast(2.5f) else 0f
        val availWidthPx = (metrics.columnWidth - padX * 2f).coerceAtLeast(metrics.messageFontSizePx)
        val maxWInt = availWidthPx.roundToInt().coerceAtLeast(1)

        val userText = when {
            giftDisplay != null -> giftDisplay.userLine
            metrics.showUser -> DanmakuChatLayout.resolveChatUserDisplay(item)
            else -> null
        }
        val userColor = when {
            giftDisplay != null -> Color(giftDisplay.accentArgb)
            else -> Color(DanmakuChatLayout.userColorArgbFor(item))
        }
        val userLayout = userText?.let { name ->
            textMeasurer.measure(
                text = name,
                style = userTextStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                constraints = Constraints(maxWidth = maxWInt),
            )
        }

        val bodyRawText = giftDisplay?.bodyLine ?: item.text.trim()
        val hasResolvedEmotes = giftDisplay == null &&
            item.emotes.isNotEmpty() &&
            item.emotes.values.any { emoteBitmaps[it.url] != null }

        var pureLayout: TextLayoutResult? = null
        var richLines: List<ChatBodyLine> = emptyList()
        val richLayouts = HashMap<String, TextLayoutResult>()
        val bodyHeight: Float

        if (!hasResolvedEmotes) {
            pureLayout = textMeasurer.measure(
                text = bodyRawText,
                style = bodyTextStyle,
                maxLines = DanmakuChatLayout.MAX_BODY_LINES,
                overflow = TextOverflow.Ellipsis,
                constraints = Constraints(maxWidth = maxWInt),
            )
            bodyHeight = pureLayout.size.height.toFloat()
        } else {
            val inlineWidthCache = HashMap<String, Float>()
            fun measureInline(s: String): Float = inlineWidthCache.getOrPut(s) {
                if (s.isEmpty()) 0f
                else {
                    val res = textMeasurer.measure(s, bodyTextStyle, maxLines = 1)
                    richLayouts[s] = res
                    res.size.width.toFloat()
                }
            }
            richLines = DanmakuChatLayout.layoutChatBodyRuns(
                text = bodyRawText,
                emotes = item.emotes,
                maxWidthPx = availWidthPx,
                fontSizePx = metrics.messageFontSizePx,
                lineHeightPx = bodyLineHeightPx,
                emoteImagesAvailable = { url ->
                    emoteBitmaps[url]?.let { it.width.toFloat() to it.height.toFloat() }
                },
                measureTextWidth = ::measureInline,
            )
            bodyHeight = richLines.sumOf { it.height.toDouble() }.toFloat().coerceAtLeast(bodyLineHeightPx)
        }

        val userHeight = userLayout?.size?.height?.toFloat() ?: 0f
        val gapBetween = if (userLayout != null) metrics.lineGapPx else 0f
        val totalHeight = padY * 2f + userHeight + gapBetween + bodyHeight

        return MeasuredChatEntry(
            userLayout = userLayout,
            userColor = userColor,
            pureBodyLayout = pureLayout,
            richBodyLines = richLines,
            richBodyLayouts = richLayouts,
            isGift = isGift,
            giftBgColor = giftDisplay?.let { Color(it.bgArgb).copy(alpha = 0.56f) } ?: Color.Transparent,
            giftAccentColor = giftDisplay?.let { Color(it.accentArgb) } ?: Color.Transparent,
            totalHeightPx = totalHeight,
            padXPx = padX,
            padYPx = padY,
        ).also { entryCache[item] = it }
    }

    val fadeBrush = remember(metrics.panelTop, metrics.fadeHeightPx) {
        if (metrics.fadeHeightPx > 1f) {
            Brush.verticalGradient(
                0f to Color.Transparent,
                1f to Color.Black,
                startY = metrics.panelTop,
                endY = metrics.panelTop + metrics.fadeHeightPx,
            )
        } else {
            null
        }
    }

    Box(modifier = modifier.fillMaxSize().testTag("danmaku_chat_overlay")) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = metrics.fillAlpha
                    compositingStrategy = CompositingStrategy.Offscreen
                },
        ) {
            val nowMs = playheadMsProvider()
            val realVisible = if (sortedItems.isNotEmpty()) {
                DanmakuChatLayout.visibleChatWindow(
                    sortedItems = sortedItems,
                    nowMillis = nowMs,
                    windowMillis = metrics.windowMillis,
                )
            } else {
                emptyList()
            }
            val usingSample = realVisible.isEmpty() && showSampleWhenEmpty
            val visible = if (usingSample) SAMPLE_CHAT_PREVIEW_ITEMS else realVisible
            val effectiveNowMs = if (usingSample) 3_600L else nowMs
            if (visible.isEmpty()) return@Canvas

            val measured = visible.map(::measureChatEntry)
            val newest = visible.lastOrNull()
            val newestMeasured = measured.lastOrNull()
            val pushDownPx = DanmakuChatLayout.computeEnterPushPx(
                newestItemAtMillis = newest?.atMillis,
                nowMillis = effectiveNowMs,
                enterAnimMillis = metrics.enterAnimMillis,
                newestSlotHeightPx = (newestMeasured?.totalHeightPx ?: 0f) + metrics.itemGapPx,
            )

            clipRect(
                left = metrics.panelLeft - outlineBleed,
                top = metrics.panelTop,
                right = metrics.panelRight + outlineBleed,
                bottom = metrics.panelBottom + outlineBleed,
            ) {
                var cursorBottom = metrics.panelBottom + pushDownPx
                for (i in visible.indices.reversed()) {
                    val entry = measured[i]
                    val itemTop = cursorBottom - entry.totalHeightPx
                    cursorBottom = itemTop - metrics.itemGapPx
                    if (itemTop + entry.totalHeightPx <= metrics.panelTop) break

                    drawChatEntry(
                        entry = entry,
                        left = metrics.panelLeft,
                        top = itemTop,
                        columnWidth = metrics.columnWidth,
                        lineGapPx = metrics.lineGapPx,
                        outlineColor = outlineColor,
                        userOutlineStroke = userOutlineStroke,
                        bodyOutlineStroke = bodyOutlineStroke,
                        textMeasurer = textMeasurer,
                        bodyTextStyle = bodyTextStyle,
                        emoteBitmaps = emoteBitmaps,
                    )
                }

                if (fadeBrush != null) {
                    drawRect(
                        brush = fadeBrush,
                        topLeft = Offset(metrics.panelLeft - outlineBleed, metrics.panelTop),
                        size = Size(metrics.columnWidth + outlineBleed * 2f, metrics.fadeHeightPx),
                        blendMode = BlendMode.DstIn,
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawChatEntry(
    entry: MeasuredChatEntry,
    left: Float,
    top: Float,
    columnWidth: Float,
    lineGapPx: Float,
    outlineColor: Color,
    userOutlineStroke: Stroke,
    bodyOutlineStroke: Stroke,
    textMeasurer: TextMeasurer,
    bodyTextStyle: TextStyle,
    emoteBitmaps: Map<String, ImageBitmap>,
) {
    if (entry.isGift) {
        val radius = 6f
        drawRoundRect(
            color = entry.giftBgColor,
            topLeft = Offset(left, top),
            size = Size(columnWidth, entry.totalHeightPx),
            cornerRadius = CornerRadius(radius, radius),
        )
        drawRoundRect(
            color = entry.giftAccentColor.copy(alpha = 0.78f),
            topLeft = Offset(left, top),
            size = Size(3.5f, entry.totalHeightPx),
            cornerRadius = CornerRadius(2f, 2f),
        )
    }

    val contentX = left + entry.padXPx
    var contentY = top + entry.padYPx

    entry.userLayout?.let { userLayout ->
        drawText(userLayout, color = outlineColor, topLeft = Offset(contentX, contentY), drawStyle = userOutlineStroke)
        drawText(userLayout, color = entry.userColor, topLeft = Offset(contentX, contentY))
        contentY += userLayout.size.height.toFloat() + lineGapPx
    }

    entry.pureBodyLayout?.let { pureLayout ->
        drawText(pureLayout, color = outlineColor, topLeft = Offset(contentX, contentY), drawStyle = bodyOutlineStroke)
        drawText(pureLayout, color = Color.White, topLeft = Offset(contentX, contentY))
        return
    }

    var lineY = contentY
    for (line in entry.richBodyLines) {
        var cursorX = contentX
        for (run in line.runs) {
            when (run) {
                is ChatBodyRun.Text -> {
                    val layout = entry.richBodyLayouts[run.text] ?: textMeasurer.measure(run.text, bodyTextStyle, maxLines = 1)
                    val textTop = lineY + (line.height - layout.size.height.toFloat()) * 0.5f
                    drawText(layout, color = outlineColor, topLeft = Offset(cursorX, textTop), drawStyle = bodyOutlineStroke)
                    drawText(layout, color = Color.White, topLeft = Offset(cursorX, textTop))
                    cursorX += layout.size.width.toFloat()
                }
                is ChatBodyRun.Emote -> {
                    val bmp = emoteBitmaps[run.url]
                    if (bmp != null) {
                        val w = run.width.roundToInt().coerceAtLeast(1)
                        val h = run.height.roundToInt().coerceAtLeast(1)
                        val eTop = (lineY + (line.height - run.height) * 0.5f).roundToInt()
                        val fq = if (bmp.width > w * 2f || bmp.height > h * 2f) FilterQuality.Medium else FilterQuality.High
                        drawImage(
                            image = bmp,
                            dstOffset = IntOffset(cursorX.roundToInt(), eTop),
                            dstSize = IntSize(w, h),
                            filterQuality = fq,
                        )
                        cursorX += run.width
                    } else if (run.fallbackText.isNotEmpty()) {
                        val fb = textMeasurer.measure(run.fallbackText, bodyTextStyle, maxLines = 1)
                        val textTop = lineY + (line.height - fb.size.height.toFloat()) * 0.5f
                        drawText(fb, color = outlineColor, topLeft = Offset(cursorX, textTop), drawStyle = bodyOutlineStroke)
                        drawText(fb, color = Color.White, topLeft = Offset(cursorX, textTop))
                        cursorX += fb.size.width.toFloat()
                    }
                }
            }
        }
        lineY += line.height
    }
}
