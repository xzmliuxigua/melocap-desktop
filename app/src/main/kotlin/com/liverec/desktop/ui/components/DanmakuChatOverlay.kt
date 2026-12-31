package com.liverec.desktop.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import org.jetbrains.skia.Paint as SkiaPaint
import org.jetbrains.skia.Rect as SkiaRect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.liverec.desktop.danmaku.ChatAvatarSpec
import com.liverec.desktop.danmaku.ChatBodyLine
import com.liverec.desktop.danmaku.ChatBodyRun
import com.liverec.desktop.danmaku.ChatMedalDisplay
import com.liverec.desktop.danmaku.DanmakuChatLayout
import com.liverec.desktop.danmaku.DanmakuChatMetrics
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.EmoteImages
import com.liverec.desktop.danmaku.GiftMeta
import com.liverec.desktop.data.DanmakuChatEnterAnim
import com.liverec.desktop.data.DanmakuChatLayoutMode
import com.liverec.desktop.data.DanmakuChatStyle
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppLanguage
import com.liverec.desktop.ui.theme.DesktopFontFamily
import kotlin.math.abs
import kotlin.math.roundToInt

private const val CHAT_CACHE_CAPACITY = 256

private fun localizedSampleChatItems(language: AppLanguage): List<DanmakuItem> =
    if (language == AppLanguage.ZH_CN) SAMPLE_CHAT_PREVIEW_ITEMS
    else SAMPLE_CHAT_PREVIEW_ITEMS.map { item ->
        item.copy(
            text = I18nCatalog.tr(language, item.text),
            user = I18nCatalog.tr(language, item.user),
            medalName = item.medalName?.let { I18nCatalog.tr(language, it) },
            gift = item.gift?.let { g -> g.copy(giftName = I18nCatalog.tr(language, g.giftName)) },
        )
    }

private val SAMPLE_CHAT_PREVIEW_ITEMS: List<DanmakuItem> = listOf(
    DanmakuItem(
        atMillis = 900L,
        text = "这波操作太秀了哈哈哈哈",
        user = "草莓汽水",
        uid = 1001L,
        medalName = "西瓜团",
        medalLevel = 24,
    ),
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
    DanmakuItem(
        atMillis = 2_400L,
        text = "拖框可挪位置，拽边角可调大小",
        user = "夜宵选手",
        uid = 3003L,
        medalName = "干饭人",
        medalLevel = 12,
    ),
    DanmakuItem(
        atMillis = 3_100L,
        text = "主播今天状态拉满",
        user = "午后红茶",
        uid = 4004L,
    ),
)

private data class MeasuredMedal(
    val spec: ChatMedalDisplay,
    val layout: TextLayoutResult,
    val widthPx: Float,
    val heightPx: Float,
)

private data class MeasuredChatEntry(
    val avatar: ChatAvatarSpec?,
    val avatarGlyphLayout: TextLayoutResult?,
    val medal: MeasuredMedal?,
    val userLayout: TextLayoutResult?,
    val userColor: Color,
    val compactMode: Boolean,
    val compactInlinePrefixWidthPx: Float,
    val pureBodyLayout: TextLayoutResult?,
    val pureBodyOutlineLayout: TextLayoutResult? = null,
    val richBodyLines: List<ChatBodyLine>,
    val richBodyLayouts: Map<String, TextLayoutResult>,
    val isGift: Boolean,
    val giftBgColor: Color,
    val giftAccentColor: Color,
    val bubbleWidthPx: Float,
    val totalHeightPx: Float,
    val padXPx: Float,
    val padYPx: Float,
)

/**
 * 画面右侧悬浮聊天流弹幕叠层（播放器、剪辑预览与系统设置实时画布共用同一实现）。
 *
 * - 约定 [playheadMsProvider] 返回**已扣除 `style.offsetMillis` 后的有效媒体时间戳**；
 * - 支持三套外观风格（磨砂气泡 / 统一面板 / 无框极简）与两套排版模式（双行舒适 / 同行紧凑）；
 * - 支持真实头像（[avatarBitmaps] 渐进加载）与确定性彩色首字圆形头像回退、分级粉丝勋章与礼物高能卡片；
 * - 顶部渐变使用 `Offscreen` 图层 + `BlendMode.DstIn` 一次性混透，绝不重影发黑。
 */
@Composable
fun DanmakuChatOverlay(
    items: List<DanmakuItem>,
    playheadMsProvider: () -> Long,
    viewportRect: Rect,
    style: DanmakuStyleConfig,
    emoteBitmaps: Map<String, ImageBitmap> = emptyMap(),
    avatarBitmaps: Map<String, ImageBitmap> = emptyMap(),
    sessionPlatform: PlatformId? = null,
    includeGifts: Boolean = true,
    showSampleWhenEmpty: Boolean = false,
    modifier: Modifier = Modifier,
) {
    if (viewportRect.width <= 1f || viewportRect.height <= 1f) return
    val cleanStyle = remember(style) { style.sanitized() }
    val effectiveIncludeGifts = includeGifts && cleanStyle.chatShowGifts
    val sortedItems = remember(items, cleanStyle.showNormal, effectiveIncludeGifts, cleanStyle.chatShowGifts, sessionPlatform) {
        DanmakuChatLayout.prepareChatStreamItems(
            items = items,
            includeNormal = cleanStyle.showNormal,
            includeGifts = effectiveIncludeGifts,
            sessionPlatform = sessionPlatform,
            showChatGifts = cleanStyle.chatShowGifts,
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
    val medalFontSp = with(density) { metrics.medalFontSizePx.toSp() }
    val avatarGlyphSp = with(density) { (metrics.avatarSizePx * 0.46f).coerceIn(8f, 26f).toSp() }

    val softShadow = remember(metrics.useStrongOutline) {
        if (metrics.useStrongOutline) {
            Shadow(color = Color.Black.copy(alpha = 0.65f), offset = Offset(0f, 1.2f), blurRadius = 3f)
        } else {
            Shadow(color = Color.Black.copy(alpha = 0.45f), offset = Offset(0f, 1f), blurRadius = 2.4f)
        }
    }
    val userTextStyle = remember(userFontSp, softShadow) {
        TextStyle(
            color = Color.White,
            fontFamily = DesktopFontFamily,
            fontSize = userFontSp,
            fontWeight = FontWeight.SemiBold,
            shadow = softShadow,
        )
    }
    val bodyTextStyle = remember(bodyFontSp, softShadow, metrics.useStrongOutline) {
        TextStyle(
            color = Color.White,
            fontFamily = DesktopFontFamily,
            fontSize = bodyFontSp,
            fontWeight = if (metrics.useStrongOutline) FontWeight.Bold else FontWeight.Medium,
            shadow = softShadow,
        )
    }
    val medalTextStyle = remember(medalFontSp) {
        TextStyle(
            color = Color.White,
            fontFamily = DesktopFontFamily,
            fontSize = medalFontSp,
            fontWeight = FontWeight.SemiBold,
        )
    }
    val avatarGlyphStyle = remember(avatarGlyphSp) {
        TextStyle(
            color = Color.White,
            fontFamily = DesktopFontFamily,
            fontSize = avatarGlyphSp,
            fontWeight = FontWeight.Bold,
            shadow = Shadow(color = Color.Black.copy(alpha = 0.35f), offset = Offset(0f, 0.8f), blurRadius = 1.6f),
        )
    }
    val userOutlineStroke = remember(metrics.outlineWidthPx) {
        Stroke(width = (metrics.outlineWidthPx * 1.50f).coerceAtLeast(1.5f), join = StrokeJoin.Round)
    }
    val bodyOutlineStroke = remember(metrics.outlineWidthPx) {
        Stroke(width = (metrics.outlineWidthPx * 1.95f).coerceAtLeast(1.9f), join = StrokeJoin.Round)
    }
    val outlineColor = remember { Color.Black.copy(alpha = 0.86f) }

    val outlineBleed = remember(metrics.outlineWidthPx, metrics.chatStyle) {
        val base = (metrics.outlineWidthPx * 1.5f).coerceAtLeast(4f)
        if (metrics.chatStyle == DanmakuChatStyle.MINIMAL) base else maxOf(base, 6f)
    }

    val innerLeft = metrics.panelLeft + metrics.panelPadPx
    val innerTop = metrics.panelTop + metrics.panelPadPx
    val innerBottom = (metrics.panelBottom - metrics.panelPadPx).coerceAtLeast(innerTop + 1f)
    val innerColumnWidth = (metrics.columnWidth - metrics.panelPadPx * 2f).coerceAtLeast(metrics.messageFontSizePx * 2f)

    val entryCache = remember(
        innerColumnWidth,
        metrics.messageFontSizePx,
        metrics.userFontSizePx,
        metrics.medalFontSizePx,
        metrics.showUser,
        metrics.showAvatar,
        metrics.showMedal,
        metrics.chatStyle,
        metrics.chatLayout,
        metrics.bgOpacity,
        metrics.cornerRadiusPx,
        metrics.bubblePadXPx,
        metrics.bubblePadYPx,
        metrics.avatarSizePx,
        metrics.avatarGapPx,
        metrics.lineGapPx,
        metrics.maxLines,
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
    val avatarGlyphCache = remember(avatarGlyphStyle) {
        object : LinkedHashMap<String, TextLayoutResult>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TextLayoutResult>?): Boolean =
                size > CHAT_CACHE_CAPACITY
        }
    }

    fun measureChatEntry(item: DanmakuItem): MeasuredChatEntry {
        entryCache[item]?.let { return it }
        val isGift = DanmakuChatLayout.isGiftOrMemberEvent(item, sessionPlatform)
        val giftDisplay = if (isGift) DanmakuChatLayout.resolveGiftDisplay(item) else null

        val padX = when {
            isGift -> (metrics.messageFontSizePx * 0.56f).coerceIn(7f, 20f)
            else -> metrics.bubblePadXPx
        }
        val padY = when {
            isGift -> (metrics.messageFontSizePx * 0.36f).coerceIn(4.5f, 14f)
            else -> metrics.bubblePadYPx
        }

        val avatarSpec = if (metrics.showAvatar) {
            DanmakuChatLayout.resolveChatAvatar(item, isGift = isGift, giftAccentArgb = giftDisplay?.accentArgb)
        } else {
            null
        }
        val avatarGlyphLayout = avatarSpec?.let { spec ->
            avatarGlyphCache.getOrPut(spec.glyph) {
                textMeasurer.measure(spec.glyph, avatarGlyphStyle, maxLines = 1)
            }
        }
        val avatarReservePx = if (avatarSpec != null) metrics.avatarSizePx + metrics.avatarGapPx else 0f
        val textColumnMaxW = (innerColumnWidth - padX * 2f - avatarReservePx).coerceAtLeast(metrics.messageFontSizePx * 2f)
        val maxWInt = textColumnMaxW.roundToInt().coerceAtLeast(1)

        val medalSpec = if (metrics.showMedal && !isGift) DanmakuChatLayout.resolveMedalDisplay(item) else null
        val measuredMedal = medalSpec?.let { spec ->
            val pillPadX = (metrics.medalFontSizePx * 0.42f).coerceIn(3.5f, 9f)
            val pillPadY = (metrics.medalFontSizePx * 0.16f).coerceIn(1.2f, 4f)
            val maxMedalTextW = (textColumnMaxW * 0.45f).roundToInt().coerceAtLeast(12)
            val layout = textMeasurer.measure(
                text = spec.label,
                style = medalTextStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                constraints = Constraints(maxWidth = maxMedalTextW),
            )
            MeasuredMedal(
                spec = spec,
                layout = layout,
                widthPx = layout.size.width.toFloat() + pillPadX * 2f,
                heightPx = layout.size.height.toFloat() + pillPadY * 2f,
            )
        }
        val medalGapPx = if (measuredMedal != null) (metrics.messageFontSizePx * 0.30f).coerceIn(4f, 9f) else 0f

        val userText = when {
            giftDisplay != null -> giftDisplay.userLine
            metrics.showUser -> DanmakuChatLayout.resolveChatUserDisplay(item)
            else -> null
        }
        val userColor = when {
            giftDisplay != null -> Color(giftDisplay.accentArgb)
            else -> Color(DanmakuChatLayout.userColorArgbFor(item))
        }

        val bodyRawText = giftDisplay?.bodyLine ?: item.text.trim()
        val hasResolvedEmotes = giftDisplay == null &&
            item.emotes.isNotEmpty() &&
            item.emotes.values.any { emoteBitmaps[it.url] != null }
        val useCompact = !isGift && metrics.chatLayout == DanmakuChatLayoutMode.COMPACT

        var userLayout: TextLayoutResult? = null
        var pureLayout: TextLayoutResult? = null
        var pureOutlineLayout: TextLayoutResult? = null
        var richLines: List<ChatBodyLine> = emptyList()
        val richLayouts = HashMap<String, TextLayoutResult>()
        var compactPrefixPx = 0f
        val contentHeight: Float
        val contentActualWidth: Float

        if (useCompact) {
            val medalPrefixPx = if (measuredMedal != null) measuredMedal.widthPx + medalGapPx else 0f
            if (!hasResolvedEmotes) {
                val indentSp = with(density) { medalPrefixPx.toSp() }
                val annotated = buildAnnotatedString {
                    withStyle(ParagraphStyle(textIndent = TextIndent(firstLine = indentSp))) {
                        if (userText != null) {
                            withStyle(SpanStyle(color = userColor, fontWeight = FontWeight.SemiBold)) {
                                append(userText)
                                append("：")
                            }
                        }
                        append(bodyRawText)
                    }
                }
                pureLayout = textMeasurer.measure(
                    text = annotated,
                    style = bodyTextStyle,
                    maxLines = metrics.maxLines,
                    overflow = TextOverflow.Ellipsis,
                    constraints = Constraints(maxWidth = maxWInt),
                )
                if (metrics.useStrongOutline && userText != null) {
                    val outlineAnnotated = buildAnnotatedString {
                        withStyle(ParagraphStyle(textIndent = TextIndent(firstLine = indentSp))) {
                            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                                append(userText)
                                append("：")
                            }
                            append(bodyRawText)
                        }
                    }
                    pureOutlineLayout = textMeasurer.measure(
                        text = outlineAnnotated,
                        style = bodyTextStyle.copy(shadow = null),
                        maxLines = metrics.maxLines,
                        overflow = TextOverflow.Ellipsis,
                        constraints = Constraints(maxWidth = maxWInt),
                    )
                }
                var widestLine = 0f
                for (ln in 0 until pureLayout.lineCount) {
                    widestLine = maxOf(widestLine, pureLayout.getLineRight(ln))
                }
                contentActualWidth = maxOf(widestLine, medalPrefixPx)
                contentHeight = maxOf(pureLayout.size.height.toFloat(), measuredMedal?.heightPx ?: 0f)
                compactPrefixPx = medalPrefixPx
            } else {
                val userPrefixStr = userText?.let { "$it：" }
                val userPrefixLayout = userPrefixStr?.let { name ->
                    val maxNameW = (textColumnMaxW - medalPrefixPx - metrics.messageFontSizePx * 2f)
                        .roundToInt().coerceAtLeast(16)
                    textMeasurer.measure(
                        text = name,
                        style = bodyTextStyle.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        constraints = Constraints(maxWidth = maxNameW),
                    )
                }
                userLayout = userPrefixLayout
                compactPrefixPx = medalPrefixPx + (userPrefixLayout?.size?.width?.toFloat() ?: 0f)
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
                    maxWidthPx = textColumnMaxW,
                    fontSizePx = metrics.messageFontSizePx,
                    lineHeightPx = bodyLineHeightPx,
                    emoteImagesAvailable = { url ->
                        emoteBitmaps[url]?.let { it.width.toFloat() to it.height.toFloat() }
                    },
                    measureTextWidth = ::measureInline,
                    maxLines = metrics.maxLines,
                    firstLineOffsetPx = compactPrefixPx,
                )
                val firstLineW = (richLines.firstOrNull()?.width ?: 0f) + compactPrefixPx
                val restMaxW = richLines.drop(1).maxOfOrNull { it.width } ?: 0f
                contentActualWidth = maxOf(firstLineW, restMaxW)
                contentHeight = maxOf(
                    richLines.sumOf { it.height.toDouble() }.toFloat().coerceAtLeast(bodyLineHeightPx),
                    measuredMedal?.heightPx ?: 0f,
                )
            }
        } else {
            val headerAvailW = (textColumnMaxW - (measuredMedal?.widthPx ?: 0f) - medalGapPx)
                .roundToInt().coerceAtLeast(16)
            userLayout = userText?.let { name ->
                textMeasurer.measure(
                    text = name,
                    style = userTextStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    constraints = Constraints(maxWidth = headerAvailW),
                )
            }
            val headerWidth = (measuredMedal?.widthPx ?: 0f) +
                (if (measuredMedal != null && userLayout != null) medalGapPx else 0f) +
                (userLayout?.size?.width?.toFloat() ?: 0f)
            val headerHeight = maxOf(measuredMedal?.heightPx ?: 0f, userLayout?.size?.height?.toFloat() ?: 0f)

            val bodyHeight: Float
            val bodyActualWidth: Float
            if (!hasResolvedEmotes) {
                pureLayout = textMeasurer.measure(
                    text = bodyRawText,
                    style = bodyTextStyle,
                    maxLines = metrics.maxLines,
                    overflow = TextOverflow.Ellipsis,
                    constraints = Constraints(maxWidth = maxWInt),
                )
                bodyHeight = pureLayout.size.height.toFloat()
                var widest = 0f
                for (ln in 0 until pureLayout.lineCount) {
                    widest = maxOf(widest, pureLayout.getLineRight(ln))
                }
                bodyActualWidth = widest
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
                    maxWidthPx = textColumnMaxW,
                    fontSizePx = metrics.messageFontSizePx,
                    lineHeightPx = bodyLineHeightPx,
                    emoteImagesAvailable = { url ->
                        emoteBitmaps[url]?.let { it.width.toFloat() to it.height.toFloat() }
                    },
                    measureTextWidth = ::measureInline,
                    maxLines = metrics.maxLines,
                )
                bodyHeight = richLines.sumOf { it.height.toDouble() }.toFloat().coerceAtLeast(bodyLineHeightPx)
                bodyActualWidth = richLines.maxOfOrNull { it.width } ?: 0f
            }
            val gapBetween = if (headerHeight > 0f) metrics.lineGapPx else 0f
            contentHeight = headerHeight + gapBetween + bodyHeight
            contentActualWidth = maxOf(headerWidth, bodyActualWidth)
        }

        val innerHeight = maxOf(contentHeight, if (avatarSpec != null) metrics.avatarSizePx else 0f)
        val totalHeight = padY * 2f + innerHeight
        val adaptiveBubbleW = (padX * 2f + avatarReservePx + contentActualWidth + 1.5f)
            .coerceIn(minOf(innerColumnWidth, padX * 2f + avatarReservePx + metrics.messageFontSizePx * 2f), innerColumnWidth)
        val finalBubbleW = if (isGift || metrics.chatStyle == DanmakuChatStyle.PANEL) innerColumnWidth else adaptiveBubbleW

        return MeasuredChatEntry(
            avatar = avatarSpec,
            avatarGlyphLayout = avatarGlyphLayout,
            medal = measuredMedal,
            userLayout = userLayout,
            userColor = userColor,
            compactMode = useCompact,
            compactInlinePrefixWidthPx = compactPrefixPx,
            pureBodyLayout = pureLayout,
            pureBodyOutlineLayout = pureOutlineLayout,
            richBodyLines = richLines,
            richBodyLayouts = richLayouts,
            isGift = isGift,
            giftBgColor = giftDisplay?.let { Color(it.bgArgb).copy(alpha = maxOf(0.54f, metrics.bgOpacity.coerceIn(0.45f, 0.80f))) }
                ?: Color.Transparent,
            giftAccentColor = giftDisplay?.let { Color(it.accentArgb) } ?: Color.Transparent,
            bubbleWidthPx = finalBubbleW,
            totalHeightPx = totalHeight,
            padXPx = padX,
            padYPx = padY,
        ).also { entryCache[item] = it }
    }

    val fadeBrush = remember(innerTop, metrics.fadeHeightPx) {
        if (metrics.fadeHeightPx > 1f) {
            Brush.verticalGradient(
                0f to Color.Transparent,
                1f to Color.Black,
                startY = innerTop,
                endY = innerTop + metrics.fadeHeightPx,
            )
        } else {
            null
        }
    }

    val language = LocalAppLanguage.current
    val sampleItems = remember(cleanStyle.showNormal, effectiveIncludeGifts, cleanStyle.chatShowGifts, language) {
        DanmakuChatLayout.prepareChatStreamItems(
            items = localizedSampleChatItems(language),
            includeNormal = cleanStyle.showNormal,
            includeGifts = effectiveIncludeGifts,
            sessionPlatform = PlatformId.BILIBILI,
            showChatGifts = cleanStyle.chatShowGifts,
        )
    }

    Box(modifier = modifier.fillMaxSize().testTag("danmaku_chat_overlay")) {
        // 统一面板外框放在外层，仅在当前窗口有可见消息（或示例）时绘制，与 Skia 硬压制 1:1 保持一致
        if (metrics.chatStyle == DanmakuChatStyle.PANEL && metrics.bgOpacity > 0.01f) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = metrics.fillAlpha },
            ) {
                val nowMs = playheadMsProvider()
                val hasVisible = (sortedItems.isNotEmpty() &&
                    DanmakuChatLayout.visibleChatWindow(
                        sortedItems = sortedItems,
                        nowMillis = nowMs,
                        windowMillis = metrics.windowMillis,
                        maxItems = 1,
                    ).isNotEmpty()) || (showSampleWhenEmpty && sampleItems.isNotEmpty())
                if (!hasVisible) return@Canvas
                val r = CornerRadius(metrics.cornerRadiusPx, metrics.cornerRadiusPx)
                val panelPos = Offset(metrics.panelLeft, metrics.panelTop)
                val panelSz = Size(metrics.columnWidth, metrics.panelHeight)
                drawRoundRect(
                    color = Color(0xFF0B0E14).copy(alpha = metrics.bgOpacity),
                    topLeft = panelPos,
                    size = panelSz,
                    cornerRadius = r,
                )
                drawRoundRect(
                    color = Color.White.copy(alpha = (metrics.bgOpacity * 0.16f).coerceIn(0.04f, 0.11f)),
                    topLeft = panelPos,
                    size = panelSz,
                    cornerRadius = r,
                    style = Stroke(width = 0.8f),
                )
            }
        }

        val layerPaint = remember { SkiaPaint() }
        DisposableEffect(layerPaint) {
            onDispose { runCatching { layerPaint.close() } }
        }
        Canvas(modifier = Modifier.fillMaxSize()) {
            val nowMs = playheadMsProvider()
            val realVisible = if (sortedItems.isNotEmpty()) {
                DanmakuChatLayout.visibleChatWindow(
                    sortedItems = sortedItems,
                    nowMillis = nowMs,
                    windowMillis = metrics.windowMillis,
                    maxItems = metrics.maxItems,
                )
            } else {
                emptyList()
            }
            val usingSample = realVisible.isEmpty() && showSampleWhenEmpty
            val visible = if (usingSample) sampleItems.takeLast(metrics.maxItems) else realVisible
            val effectiveNowMs = if (usingSample) (if (nowMs > 0L) nowMs else 3_600L) else nowMs
            val activeAvatarBitmaps = if (usingSample) emptyMap() else avatarBitmaps
            if (visible.isEmpty()) return@Canvas

            val measured = visible.map(::measureChatEntry)
            val newest = visible.lastOrNull()
            val newestMeasured = measured.lastOrNull()
            val pushDownPx = DanmakuChatLayout.computeEnterPushPx(
                newestItemAtMillis = newest?.atMillis,
                nowMillis = effectiveNowMs,
                enterAnimMillis = metrics.enterAnimMillis,
                newestSlotHeightPx = (newestMeasured?.totalHeightPx ?: 0f) + metrics.itemGapPx,
                animStyle = metrics.enterAnimStyle,
            )

            val popRightExtra = if (metrics.enterAnimStyle == DanmakuChatEnterAnim.POP && metrics.chatStyle != DanmakuChatStyle.PANEL) {
                (innerColumnWidth * 0.04f).coerceIn(4f, 28f)
            } else {
                0f
            }
            val clipLeft = innerLeft - outlineBleed
            val clipRight = innerLeft + innerColumnWidth + outlineBleed + popRightExtra
            val clipBottom = innerBottom + outlineBleed
            val needsOffscreen = fadeBrush != null || metrics.fillAlpha < 0.999f
            clipRect(
                left = clipLeft,
                top = innerTop,
                right = clipRight,
                bottom = clipBottom,
            ) {
                // 仅对聊天面板自身紧致矩形启用离屏合成，替代原先全屏 Offscreen FBO，默认配置省约 80% 像素填充。
                val native = drawContext.canvas.nativeCanvas
                val savedLayer = if (needsOffscreen) {
                    val l = clipLeft.coerceAtLeast(0f)
                    val t = innerTop.coerceAtLeast(0f)
                    val r = clipRight.coerceAtMost(size.width)
                    val b = clipBottom.coerceAtMost(size.height)
                    if (r <= l || b <= t) return@clipRect
                    layerPaint.alpha = (metrics.fillAlpha * 255f).roundToInt().coerceIn(0, 255)
                    native.saveLayer(SkiaRect.makeLTRB(l, t, r, b), layerPaint)
                } else {
                    -1
                }
                try {
                    var cursorBottom = innerBottom + pushDownPx
                    for (i in visible.indices.reversed()) {
                        val item = visible[i]
                        val entry = measured[i]
                        val itemTop = cursorBottom - entry.totalHeightPx
                        cursorBottom = itemTop - metrics.itemGapPx
                        if (itemTop + entry.totalHeightPx <= innerTop) break
                        val tf = DanmakuChatLayout.computeEnterTransform(
                            itemAtMillis = item.atMillis,
                            nowMillis = effectiveNowMs,
                            enterAnimMillis = metrics.enterAnimMillis,
                            animStyle = metrics.enterAnimStyle,
                            columnWidthPx = innerColumnWidth,
                            itemHeightPx = entry.totalHeightPx,
                        )
                        if (tf.alpha <= 0.004f) continue
                        val hasGeoTransform = abs(tf.offsetXPx) >= 0.05f ||
                            abs(tf.offsetYPx) >= 0.05f ||
                            abs(tf.scale - 1f) > 0.001f
                        if (hasGeoTransform) {
                            withTransform({
                                translate(left = tf.offsetXPx, top = tf.offsetYPx)
                                if (abs(tf.scale - 1f) > 0.001f) {
                                    scale(
                                        scaleX = tf.scale,
                                        scaleY = tf.scale,
                                        pivot = Offset(
                                            innerLeft + entry.bubbleWidthPx * 0.25f,
                                            itemTop + entry.totalHeightPx * 0.5f,
                                        ),
                                    )
                                }
                            }) {
                                drawChatEntry(
                                    entry = entry,
                                    metrics = metrics,
                                    left = innerLeft,
                                    top = itemTop,
                                    enterAlpha = tf.alpha,
                                    outlineColor = outlineColor,
                                    userOutlineStroke = userOutlineStroke,
                                    bodyOutlineStroke = bodyOutlineStroke,
                                    textMeasurer = textMeasurer,
                                    bodyTextStyle = bodyTextStyle,
                                    emoteBitmaps = emoteBitmaps,
                                    avatarBitmaps = activeAvatarBitmaps,
                                )
                            }
                        } else {
                            drawChatEntry(
                                entry = entry,
                                metrics = metrics,
                                left = innerLeft,
                                top = itemTop,
                                enterAlpha = tf.alpha,
                                outlineColor = outlineColor,
                                userOutlineStroke = userOutlineStroke,
                                bodyOutlineStroke = bodyOutlineStroke,
                                textMeasurer = textMeasurer,
                                bodyTextStyle = bodyTextStyle,
                                emoteBitmaps = emoteBitmaps,
                                avatarBitmaps = activeAvatarBitmaps,
                            )
                        }
                    }

                    if (fadeBrush != null) {
                        drawRect(
                            brush = fadeBrush,
                            topLeft = Offset(innerLeft - outlineBleed, innerTop),
                            size = Size(innerColumnWidth + outlineBleed * 2f, metrics.fadeHeightPx),
                            blendMode = BlendMode.DstIn,
                        )
                    }
                } finally {
                    if (needsOffscreen && savedLayer >= 0) {
                        native.restoreToCount(savedLayer)
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawChatEntry(
    entry: MeasuredChatEntry,
    metrics: DanmakuChatMetrics,
    left: Float,
    top: Float,
    enterAlpha: Float,
    outlineColor: Color,
    userOutlineStroke: Stroke,
    bodyOutlineStroke: Stroke,
    textMeasurer: TextMeasurer,
    bodyTextStyle: TextStyle,
    emoteBitmaps: Map<String, ImageBitmap>,
    avatarBitmaps: Map<String, ImageBitmap>,
) {
    val a = enterAlpha.coerceIn(0f, 1f)
    val radiusPx = if (entry.isGift) metrics.cornerRadiusPx.coerceIn(6f, 14f) else metrics.cornerRadiusPx
    val corner = CornerRadius(radiusPx, radiusPx)

    if (entry.isGift) {
        val giftRectSize = Size(entry.bubbleWidthPx, entry.totalHeightPx)
        drawRoundRect(
            color = entry.giftBgColor.copy(alpha = entry.giftBgColor.alpha * a),
            topLeft = Offset(left, top),
            size = giftRectSize,
            cornerRadius = corner,
        )
        drawRoundRect(
            color = entry.giftAccentColor.copy(alpha = 0.24f * a),
            topLeft = Offset(left, top),
            size = giftRectSize,
            cornerRadius = corner,
            style = Stroke(width = 0.8f),
        )
        val barInset = (entry.totalHeightPx * 0.16f).coerceIn(3f, 6f)
        drawRoundRect(
            color = entry.giftAccentColor.copy(alpha = 0.85f * a),
            topLeft = Offset(left + 1.5f, top + barInset),
            size = Size(2.5f, (entry.totalHeightPx - barInset * 2f).coerceAtLeast(4f)),
            cornerRadius = CornerRadius(1.5f, 1.5f),
        )
    } else if (metrics.chatStyle == DanmakuChatStyle.BUBBLE && metrics.bgOpacity > 0.01f) {
        val bubbleSize = Size(entry.bubbleWidthPx, entry.totalHeightPx)
        drawRoundRect(
            color = Color(0xFF0C0F15).copy(alpha = metrics.bgOpacity * a),
            topLeft = Offset(left, top),
            size = bubbleSize,
            cornerRadius = corner,
        )
        drawRoundRect(
            color = Color.White.copy(alpha = (metrics.bgOpacity * 0.16f).coerceIn(0.04f, 0.11f) * a),
            topLeft = Offset(left, top),
            size = bubbleSize,
            cornerRadius = corner,
            style = Stroke(width = 0.75f),
        )
    }

    var contentX = left + entry.padXPx
    val contentTop = top + entry.padYPx
    val innerHeight = entry.totalHeightPx - entry.padYPx * 2f

    entry.avatar?.let { spec ->
        val avatarSize = metrics.avatarSizePx
        val avatarY = if (entry.compactMode || (!entry.isGift && entry.userLayout == null && entry.medal == null)) {
            contentTop + ((innerHeight - avatarSize) * 0.5f).coerceAtLeast(0f)
        } else {
            contentTop + 1f
        }
        val resolvedAvatarBitmap = spec.faceUrl?.let { avatarBitmaps[it] }
            ?: spec.uid.takeIf { it > 0L }?.let { avatarBitmaps[EmoteImages.chatAvatarUidKey(it)] }
        drawChatAvatar(
            spec = spec,
            glyphLayout = entry.avatarGlyphLayout,
            bitmap = resolvedAvatarBitmap,
            left = contentX,
            top = avatarY,
            sizePx = avatarSize,
            alpha = a,
        )
        contentX += avatarSize + metrics.avatarGapPx
    }

    val strongOutline = metrics.useStrongOutline && !entry.isGift
    val effOutline = outlineColor.copy(alpha = outlineColor.alpha * a)

    if (entry.compactMode) {
        entry.medal?.let { medal ->
            val medalTop = contentTop + ((metrics.messageFontSizePx * 1.18f - medal.heightPx) * 0.5f).coerceAtLeast(0f)
            drawMedalPill(medal, contentX, medalTop, a)
        }
        entry.pureBodyLayout?.let { pureLayout ->
            if (strongOutline) {
                drawText(
                    entry.pureBodyOutlineLayout ?: pureLayout,
                    color = effOutline,
                    topLeft = Offset(contentX, contentTop),
                    drawStyle = bodyOutlineStroke,
                )
            }
            drawText(pureLayout, alpha = a, topLeft = Offset(contentX, contentTop))
            return
        }
        // 同行紧凑 + 表情混排
        var firstLineX = contentX
        entry.medal?.let { medal ->
            firstLineX += medal.widthPx + (metrics.messageFontSizePx * 0.30f).coerceIn(4f, 9f)
        }
        entry.userLayout?.let { userLayout ->
            val firstLineH = entry.richBodyLines.firstOrNull()?.height ?: userLayout.size.height.toFloat()
            val uTop = contentTop + ((firstLineH - userLayout.size.height.toFloat()) * 0.5f).coerceAtLeast(0f)
            if (strongOutline) {
                drawText(userLayout, color = effOutline, topLeft = Offset(firstLineX, uTop), drawStyle = bodyOutlineStroke)
            }
            drawText(userLayout, color = entry.userColor.copy(alpha = a), topLeft = Offset(firstLineX, uTop))
        }
        drawRichBodyLines(
            entry = entry,
            contentX = contentX,
            startY = contentTop,
            firstLineOffsetPx = entry.compactInlinePrefixWidthPx,
            strongOutline = strongOutline,
            outlineColor = effOutline,
            bodyOutlineStroke = bodyOutlineStroke,
            alpha = a,
            textMeasurer = textMeasurer,
            bodyTextStyle = bodyTextStyle,
            emoteBitmaps = emoteBitmaps,
        )
        return
    }

    // 双行舒适（STACKED）或礼物高亮卡片
    var contentY = contentTop
    val headerHeight = maxOf(entry.medal?.heightPx ?: 0f, entry.userLayout?.size?.height?.toFloat() ?: 0f)
    if (headerHeight > 0f) {
        var hx = contentX
        entry.medal?.let { medal ->
            val mTop = contentY + (headerHeight - medal.heightPx) * 0.5f
            drawMedalPill(medal, hx, mTop, a)
            hx += medal.widthPx + (metrics.messageFontSizePx * 0.30f).coerceIn(4f, 9f)
        }
        entry.userLayout?.let { userLayout ->
            val uTop = contentY + (headerHeight - userLayout.size.height.toFloat()) * 0.5f
            if (strongOutline) {
                drawText(userLayout, color = effOutline, topLeft = Offset(hx, uTop), drawStyle = userOutlineStroke)
            }
            drawText(userLayout, color = entry.userColor.copy(alpha = a), topLeft = Offset(hx, uTop))
        }
        contentY += headerHeight + metrics.lineGapPx
    }

    entry.pureBodyLayout?.let { pureLayout ->
        if (strongOutline) {
            drawText(pureLayout, color = effOutline, topLeft = Offset(contentX, contentY), drawStyle = bodyOutlineStroke)
        }
        drawText(pureLayout, color = Color.White.copy(alpha = a), topLeft = Offset(contentX, contentY))
        return
    }

    drawRichBodyLines(
        entry = entry,
        contentX = contentX,
        startY = contentY,
        firstLineOffsetPx = 0f,
        strongOutline = strongOutline,
        outlineColor = effOutline,
        bodyOutlineStroke = bodyOutlineStroke,
        alpha = a,
        textMeasurer = textMeasurer,
        bodyTextStyle = bodyTextStyle,
        emoteBitmaps = emoteBitmaps,
    )
}

private fun DrawScope.drawChatAvatar(
    spec: ChatAvatarSpec,
    glyphLayout: TextLayoutResult?,
    bitmap: ImageBitmap?,
    left: Float,
    top: Float,
    sizePx: Float,
    alpha: Float,
) {
    val ovalRect = Rect(left, top, left + sizePx, top + sizePx)
    val radius = sizePx * 0.5f
    val center = Offset(left + radius, top + radius)

    if (bitmap != null) {
        val clip = Path().apply { addOval(ovalRect) }
        val srcSide = minOf(bitmap.width, bitmap.height).coerceAtLeast(1)
        val srcX = (bitmap.width - srcSide) / 2
        val srcY = (bitmap.height - srcSide) / 2
        clipPath(clip) {
            drawImage(
                image = bitmap,
                srcOffset = IntOffset(srcX, srcY),
                srcSize = IntSize(srcSide, srcSide),
                dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                dstSize = IntSize(sizePx.roundToInt().coerceAtLeast(1), sizePx.roundToInt().coerceAtLeast(1)),
                alpha = alpha,
                filterQuality = FilterQuality.High,
            )
        }
    } else {
        drawCircle(
            color = Color(spec.bgTopArgb).copy(alpha = 0.92f * alpha),
            radius = radius,
            center = center,
        )
        glyphLayout?.let { layout ->
            val gx = left + (sizePx - layout.size.width.toFloat()) * 0.5f
            val gy = top + (sizePx - layout.size.height.toFloat()) * 0.5f
            drawText(layout, color = Color(0xFFE5EAF2).copy(alpha = 0.94f * alpha), topLeft = Offset(gx, gy))
        }
    }
    val ringColor = Color(spec.ringArgb)
    drawCircle(
        color = ringColor.copy(alpha = ringColor.alpha * alpha),
        radius = (radius - 0.4f).coerceAtLeast(1f),
        center = center,
        style = Stroke(width = 0.8f),
    )
}

private fun DrawScope.drawMedalPill(
    medal: MeasuredMedal,
    left: Float,
    top: Float,
    alpha: Float,
) {
    val r = CornerRadius((medal.heightPx * 0.30f).coerceIn(3f, 6f), (medal.heightPx * 0.30f).coerceIn(3f, 6f))
    val sz = Size(medal.widthPx, medal.heightPx)
    val bg = Color(medal.spec.bgArgb)
    val border = Color(medal.spec.borderArgb)
    val textInk = Color(medal.spec.textArgb)
    drawRoundRect(
        color = bg.copy(alpha = bg.alpha * alpha),
        topLeft = Offset(left, top),
        size = sz,
        cornerRadius = r,
    )
    drawRoundRect(
        color = border.copy(alpha = border.alpha * alpha),
        topLeft = Offset(left, top),
        size = sz,
        cornerRadius = r,
        style = Stroke(width = 0.75f),
    )
    val tx = left + (medal.widthPx - medal.layout.size.width.toFloat()) * 0.5f
    val ty = top + (medal.heightPx - medal.layout.size.height.toFloat()) * 0.5f
    drawText(medal.layout, color = textInk.copy(alpha = textInk.alpha * alpha), topLeft = Offset(tx, ty))
}

private fun DrawScope.drawRichBodyLines(
    entry: MeasuredChatEntry,
    contentX: Float,
    startY: Float,
    firstLineOffsetPx: Float,
    strongOutline: Boolean,
    outlineColor: Color,
    bodyOutlineStroke: Stroke,
    alpha: Float,
    textMeasurer: TextMeasurer,
    bodyTextStyle: TextStyle,
    emoteBitmaps: Map<String, ImageBitmap>,
) {
    var lineY = startY
    for ((lineIdx, line) in entry.richBodyLines.withIndex()) {
        var cursorX = contentX + if (lineIdx == 0) firstLineOffsetPx else 0f
        for (run in line.runs) {
            when (run) {
                is ChatBodyRun.Text -> {
                    val layout = entry.richBodyLayouts[run.text] ?: textMeasurer.measure(run.text, bodyTextStyle, maxLines = 1)
                    val textTop = lineY + (line.height - layout.size.height.toFloat()) * 0.5f
                    if (strongOutline) {
                        drawText(layout, color = outlineColor, topLeft = Offset(cursorX, textTop), drawStyle = bodyOutlineStroke)
                    }
                    drawText(layout, color = Color.White.copy(alpha = alpha), topLeft = Offset(cursorX, textTop))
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
                            alpha = alpha,
                            filterQuality = fq,
                        )
                        cursorX += run.width
                    } else if (run.fallbackText.isNotEmpty()) {
                        val fb = textMeasurer.measure(run.fallbackText, bodyTextStyle, maxLines = 1)
                        val textTop = lineY + (line.height - fb.size.height.toFloat()) * 0.5f
                        if (strongOutline) {
                            drawText(fb, color = outlineColor, topLeft = Offset(cursorX, textTop), drawStyle = bodyOutlineStroke)
                        }
                        drawText(fb, color = Color.White.copy(alpha = alpha), topLeft = Offset(cursorX, textTop))
                        cursorX += fb.size.width.toFloat()
                    }
                }
            }
        }
        lineY += line.height
    }
}
