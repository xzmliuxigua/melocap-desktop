package com.liverec.desktop.postprocess
import com.liverec.desktop.danmaku.tierColorsFor

import androidx.compose.ui.graphics.toArgb
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.danmaku.ActiveGiftBanner
import com.liverec.desktop.danmaku.ChatAvatarSpec
import com.liverec.desktop.danmaku.ChatBodyLine
import com.liverec.desktop.danmaku.ChatBodyRun
import com.liverec.desktop.danmaku.ChatMedalDisplay
import com.liverec.desktop.danmaku.DanmakuChatLayout
import com.liverec.desktop.danmaku.DanmakuChatMetrics
import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuFilter
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.danmaku.DanmakuTrack
import com.liverec.desktop.danmaku.EmoteImages
import com.liverec.desktop.danmaku.GiftBannerEntry
import com.liverec.desktop.danmaku.GiftBannerLogic
import com.liverec.desktop.danmaku.LoadedSkiaEmotes
import com.liverec.desktop.danmaku.Segment
import com.liverec.desktop.danmaku.SuperChatLogic
import com.liverec.desktop.danmaku.giftBannerHeading
import com.liverec.desktop.danmaku.isGiftBannerEvent
import com.liverec.desktop.danmaku.isScrollingDanmaku
import com.liverec.desktop.data.DanmakuChatEnterAnim
import com.liverec.desktop.data.DanmakuChatLayoutMode
import com.liverec.desktop.data.DanmakuChatStyle
import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.platform.PlatformId
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontSlant
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.FontWeight
import org.jetbrains.skia.FontWidth
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeJoin
import org.jetbrains.skia.Path
import org.jetbrains.skia.RRect
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Shader
import org.jetbrains.skia.Surface
import org.jetbrains.skia.paragraph.BaselineMode
import org.jetbrains.skia.paragraph.FontCollection
import org.jetbrains.skia.paragraph.Paragraph
import org.jetbrains.skia.paragraph.ParagraphBuilder
import org.jetbrains.skia.paragraph.ParagraphStyle
import org.jetbrains.skia.paragraph.PlaceholderAlignment
import org.jetbrains.skia.paragraph.PlaceholderStyle
import org.jetbrains.skia.paragraph.TextStyle
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 需要硬压制进画面的弹幕配置快照。
 * 由调用方传入过滤与时间轴对齐后的弹幕列表，交由导出管线决定走 Skia 透明叠层（含表情图）或纯文本 ASS。
 */
data class DanmakuOverlaySpec(
    val items: List<DanmakuItem>,
    val includeNormal: Boolean = true,
    val includeSuperChat: Boolean = false,
    val style: DanmakuStyleConfig = DanmakuStyleConfig(),
    val filter: DanmakuFilterConfig? = null,
    val includeGiftBanners: Boolean = false,
    val sessionPlatform: PlatformId? = null,
) {
    val effectiveStyle: DanmakuStyleConfig get() = style.sanitized()
    val effectiveIncludeNormal: Boolean get() = includeNormal && effectiveStyle.showNormal
    val effectiveIncludeSuperChat: Boolean get() = includeSuperChat && effectiveStyle.showSuperChat
    val effectiveIncludeGiftBanners: Boolean get() = includeGiftBanners

    fun resolvedItems(): List<DanmakuItem> =
        if (filter != null) DanmakuFilter.apply(items, filter) else items

    fun hasAnyEmotes(): Boolean =
        effectiveIncludeNormal && resolvedItems().any { it.isScrollingDanmaku(sessionPlatform) && it.emotes.isNotEmpty() }

    fun hasAnyGiftBanners(): Boolean =
        effectiveIncludeGiftBanners && resolvedItems().any { it.isGiftBannerEvent(sessionPlatform) }

    fun hasAnySuperChats(): Boolean =
        effectiveIncludeSuperChat && resolvedItems().any { it.kind == DanmakuKind.SUPER_CHAT }

    fun isChatStreamMode(): Boolean =
        effectiveStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM &&
            DanmakuChatLayout.prepareChatStreamItems(
                items = resolvedItems(),
                includeNormal = effectiveIncludeNormal,
                includeGifts = effectiveIncludeGiftBanners && effectiveStyle.chatShowGifts,
                sessionPlatform = sessionPlatform,
                showChatGifts = effectiveStyle.chatShowGifts,
            ).isNotEmpty()

    fun shouldUseSkiaOverlay(): Boolean =
        isChatStreamMode() || hasAnyEmotes() || hasAnyGiftBanners() || hasAnySuperChats()
}

/**
 * 基于 Skia 离屏光栅化的透明叠层：顶部弹幕及表情、左下醒目留言（SC）、右下礼物和上舰。
 *
 * ## 对齐移动端 `DanmakuCanvasOverlay` 并适配桌面 FFmpeg 管线
 * - 复用同一份 [DanmakuTrack] 切段与排轨规则，支持行内小表情、装扮表情、房间大表情与 `(xN)` 折叠后缀；
 * - 使用 Skia `ParagraphBuilder` 自动完成中/日/韩/符号系统字体回退，杜绝单字体 `drawString` 的豆腐块；
 * - 滑动窗口级单条弹幕位图缓存：一条弹幕停留一个滚动周期（30fps 下约 240 帧），仅首次入屏时排版描边贴图 1 次，
 *   后续帧直接 `drawImage` 搬运，离屏立即释放原生句柄，兼顾高吞吐与低内存；
 * - 三层均不可见时直接复用共享全零块写出，零绘图、零大块 GC 分配。
 */
internal class DanmakuOverlayRenderer(
    val videoWidth: Int,
    val videoHeight: Int,
    items: List<DanmakuItem>,
    private val emoteImages: Map<String, SkiaImage>,
    val includeNormal: Boolean = true,
    val includeSuperChat: Boolean = false,
    style: DanmakuStyleConfig = DanmakuStyleConfig(),
    filter: DanmakuFilterConfig? = null,
    val includeGiftBanners: Boolean = false,
    private val sessionPlatform: PlatformId? = null,
    giftIcons: Map<String, SkiaImage> = emptyMap(),
    // 保留 2317059 的具名参数兼容；新调用统一使用 giftIcons。
    private val giftIconImages: Map<String, SkiaImage> = giftIcons,
    private val scAvatars: Map<String, SkiaImage> = emptyMap(),
    private val preloadMissingScAvatars: Boolean = true,
    private val chatAvatars: Map<String, SkiaImage> = emptyMap(),
) : AutoCloseable {

    val appliedStyle: DanmakuStyleConfig = style.sanitized()
    val effectiveIncludeNormal: Boolean = includeNormal && appliedStyle.showNormal
    val effectiveIncludeSuperChat: Boolean = includeSuperChat && appliedStyle.showSuperChat
    private val isChatStreamMode: Boolean = appliedStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM

    private val preparedItems: List<DanmakuItem> =
        if (filter != null) DanmakuFilter.apply(items, filter) else items

    private val safeVideoWidth = videoWidth.coerceAtLeast(2)
    private val safeVideoHeight = videoHeight.coerceAtLeast(2)
    private val chatMetrics: DanmakuChatMetrics = DanmakuChatLayout.metricsFor(
        videoLeft = 0f,
        videoTop = 0f,
        videoWidth = safeVideoWidth.toFloat(),
        videoHeight = safeVideoHeight.toFloat(),
        style = appliedStyle,
    )
    internal val fontSize = DanmakuLayout.fontSizeFor(safeVideoHeight.toFloat(), appliedStyle.fontScale)
    internal val laneHeight = fontSize * DanmakuLayout.LANE_SPACING
    internal val topMargin = DanmakuLayout.topMarginFor(fontSize)
    internal val outline = DanmakuLayout.outlineWidthFor(fontSize)
    private val spritePad = ceil(outline * 2f + 2f)
    internal val laneCount = DanmakuLayout.laneCountFor(
        videoHeightPx = safeVideoHeight.toFloat(),
        laneHeightPx = laneHeight,
        areaRatio = appliedStyle.areaRatio,
        topMarginPx = topMargin,
    )
    internal val travelMillis = DanmakuLayout.travelMillisFor(appliedStyle.speedFactor)
    internal val opacityAlphaByte: Int = (appliedStyle.opacity * 255f).roundToInt().coerceIn(0, 255)
    internal val outlineAlphaByte: Int =
        (appliedStyle.opacity * DanmakuLayout.OUTLINE_ALPHA_FACTOR * 255f).roundToInt().coerceIn(0, 255)

    private val fontCollection: FontCollection = FontCollection().apply {
        setDefaultFontManager(FontMgr.default)
    }
    private val preferredFontFamilies = arrayOf(
        "DengXian",
        "Microsoft YaHei UI",
        "Microsoft YaHei",
        "Segoe UI Emoji",
        "SansSerif",
    )
    private val mediumFontStyle = FontStyle(FontWeight.MEDIUM, FontWidth.NORMAL, FontSlant.UPRIGHT)
    private val chatUserFontStyle = FontStyle(FontWeight.SEMI_BOLD, FontWidth.NORMAL, FontSlant.UPRIGHT)
    private val boldFontStyle = FontStyle.BOLD
    private val normalFontStyle = FontStyle.NORMAL

    private val strokePaint = Paint().apply {
        isAntiAlias = true
        mode = PaintMode.STROKE
        strokeWidth = outline * 2f
        strokeJoin = PaintStrokeJoin.ROUND
        color = BASE_OUTLINE_ARGB
    }
    private val chatUserStrokePaint = Paint().apply {
        isAntiAlias = true
        mode = PaintMode.STROKE
        strokeWidth = (chatMetrics.outlineWidthPx * 1.55f).coerceAtLeast(1.6f)
        strokeJoin = PaintStrokeJoin.ROUND
        color = CHAT_OUTLINE_ARGB
    }
    private val chatBodyStrokePaint = Paint().apply {
        isAntiAlias = true
        mode = PaintMode.STROKE
        strokeWidth = (chatMetrics.outlineWidthPx * 2.0f).coerceAtLeast(2.0f)
        strokeJoin = PaintStrokeJoin.ROUND
        color = CHAT_OUTLINE_ARGB
    }
    private val fillPaint = Paint().apply {
        isAntiAlias = true
        mode = PaintMode.FILL
    }
    private val chatGiftBgPaint = Paint().apply {
        isAntiAlias = true
        mode = PaintMode.FILL
    }
    // 缓存 sprite 内绘入表情图时使用满不透明，待整条弹幕/SC 合成到帧画布时由 imagePaint 一次性应用 style.opacity，
    // 既杜绝双重 alpha 折减，也消除半透明下内描边透黑、文字/表情交界处叠色增浓以及 SC 标题/底色互渗。
    private val spriteEmotePaint = Paint().apply {
        isAntiAlias = true
    }
    private val imagePaint = Paint().apply {
        isAntiAlias = true
        alpha = opacityAlphaByte
    }
    private val scBgPaint = Paint().apply {
        isAntiAlias = true
        mode = PaintMode.FILL
    }
    private val chatInnerLeft: Float = chatMetrics.panelLeft + chatMetrics.panelPadPx
    private val chatInnerTop: Float = chatMetrics.panelTop + chatMetrics.panelPadPx
    private val chatInnerBottom: Float = (chatMetrics.panelBottom - chatMetrics.panelPadPx).coerceAtLeast(chatInnerTop + 1f)
    private val chatInnerColumnWidth: Float =
        (chatMetrics.columnWidth - chatMetrics.panelPadPx * 2f).coerceAtLeast(chatMetrics.messageFontSizePx * 2f)

    private val giftImagePaint = Paint().apply { isAntiAlias = true }
    private val chatEnterAlphaPaint = Paint().apply { isAntiAlias = true }
    private val chatStrokeBorderPaint = Paint().apply {
        isAntiAlias = true
        mode = PaintMode.STROKE
    }
    private val chatFadeShader: Shader? = if (isChatStreamMode && chatMetrics.fadeHeightPx > 1f) {
        Shader.makeLinearGradient(
            0f,
            chatInnerTop,
            0f,
            chatInnerTop + chatMetrics.fadeHeightPx,
            intArrayOf(0x00000000, 0xFF000000.toInt()),
            floatArrayOf(0f, 1f),
        )
    } else {
        null
    }
    private val chatFadePaint: Paint? = chatFadeShader?.let { shader ->
        Paint().apply {
            isAntiAlias = true
            blendMode = BlendMode.DST_IN
            this.shader = shader
        }
    }

    private val textWidthCache = HashMap<String, Float>()
    private val chatTextWidthCache = HashMap<String, Float>()
    private val sampleLineHeight: Float = measureParagraph("汉", fontSize, mediumFontStyle).second.coerceAtLeast(fontSize)
    private val chatBodyFontStyle: FontStyle = if (chatMetrics.useStrongOutline) boldFontStyle else mediumFontStyle
    private val chatBodyLineHeight: Float =
        measureParagraph("汉", chatMetrics.messageFontSizePx, chatBodyFontStyle).second
            .coerceAtLeast(chatMetrics.messageFontSizePx)

    internal val track: DanmakuTrack? = if (!isChatStreamMode && effectiveIncludeNormal) {
        val scrolling = preparedItems.filter { it.isScrollingDanmaku(sessionPlatform) }
        DanmakuTrack.build(
            source = scrolling,
            laneCount = laneCount,
            viewWidthPx = safeVideoWidth.toFloat(),
            textSizePx = fontSize,
            measure = ::measureDanmakuTextWidth,
            emoteAspects = EmoteImages.aspectsOfSkia(emoteImages),
            laneHeightPx = laneHeight,
            travelMillis = travelMillis,
        )
    } else {
        null
    }

    private val chatItems: List<DanmakuItem> = if (isChatStreamMode) {
        DanmakuChatLayout.prepareChatStreamItems(
            items = preparedItems,
            includeNormal = effectiveIncludeNormal,
            includeGifts = includeGiftBanners && chatMetrics.showGifts,
            sessionPlatform = sessionPlatform,
            showChatGifts = chatMetrics.showGifts,
        )
    } else {
        emptyList()
    }

    private val scItems: List<DanmakuItem> = if (effectiveIncludeSuperChat) {
        preparedItems.filter { it.kind == DanmakuKind.SUPER_CHAT && it.text.isNotBlank() }.sortedBy { it.atMillis }
    } else {
        emptyList()
    }

    private val giftBanners = if (!isChatStreamMode && includeGiftBanners) {
        GiftBannerLogic.buildBanners(preparedItems, sessionPlatform)
    } else {
        emptyList()
    }
    private val hasSuperChats = scItems.isNotEmpty()
    private val hasGiftBanners = giftBanners.isNotEmpty()
    private val ownedScAvatars: LoadedSkiaEmotes? = if (preloadMissingScAvatars && hasSuperChats) {
        val missingUrls = scItems.mapNotNull { sc ->
            val raw = sc.userFaceUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val norm = EmoteImages.normalizeAvatarUrl(raw) ?: return@mapNotNull null
            if (raw in scAvatars || norm in scAvatars) null else norm
        }.distinct()
        if (missingUrls.isNotEmpty()) EmoteImages.preloadSkiaAvatars(missingUrls) else null
    } else {
        null
    }

    val overlayWidth: Int = evenCeil(safeVideoWidth, safeVideoWidth)

    /** 底部有卡片或聊天流时覆盖全画幅（奇数高向上补一行）；否则仅传输顶部滚动弹幕条带。 */
    val overlayHeight: Int = if (hasSuperChats || hasGiftBanners || isChatStreamMode) {
        safeVideoHeight + safeVideoHeight % 2
    } else {
        val band = ceil(topMargin + laneCount * laneHeight + sampleLineHeight + spritePad * 2f).toInt()
        evenCeil(band.coerceIn(2, safeVideoHeight), safeVideoHeight)
    }

    val frameBytes: Int = overlayWidth * overlayHeight * 4

    private val rowBytes: Int = overlayWidth * 4
    private val stripRows: Int = (STREAM_CHUNK_BYTES / rowBytes).coerceAtLeast(1).coerceAtMost(overlayHeight)
    private val frameImageInfo = ImageInfo(overlayWidth, overlayHeight, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
    private val fullStripInfo = ImageInfo(overlayWidth, stripRows, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
    private val tailStripRows: Int = overlayHeight % stripRows
    private val tailStripInfo: ImageInfo? = if (tailStripRows > 0) {
        ImageInfo(overlayWidth, tailStripRows, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
    } else {
        null
    }
    private val frameBitmap = Bitmap().also { bmp ->
        check(bmp.allocPixels(frameImageInfo)) {
            "Skia 帧缓冲分配失败：${overlayWidth}x${overlayHeight}"
        }
    }
    private val frameCanvas = Canvas(frameBitmap)

    private data class CachedSprite(
        val image: SkiaImage,
        val padPx: Float,
    )

    private data class CachedChatEntry(
        val image: SkiaImage,
        val bleedX: Float,
        val bleedY: Float,
        val logicalWidth: Float,
        val logicalHeight: Float,
    )

    private val activeSprites = LinkedHashMap<Int, CachedSprite>()
    private val activeChatEntries = LinkedHashMap<DanmakuItem, CachedChatEntry>()
    // 只缓存当前可见横幅。入/退场逐帧移动整张卡片，不重复排版文字或解码图标。
    private val activeGiftCards = HashMap<GiftBannerEntry, SkiaImage>()
    private val zeroChunk = ByteArray(STREAM_CHUNK_BYTES)
    private var closed = false

    fun emoteStatsReport(aspectCount: Int): String = when {
        isChatStreamMode -> "右侧聊天流（${chatItems.size} 条）"
        else -> track?.emoteStats?.report(aspectCount) ?: "未启用滚动弹幕"
    }

    /** 重置滑动窗口缓存（用于编码器降级重试从首帧重播）。 */
    fun resetForReplay() {
        clearSprites()
        clearChatEntries()
        evictInactiveGiftCards(emptyList())
    }

    /**
     * 渲染 [nowMillis] 时刻的透明叠层帧。
     * @return `true` 表示本帧有可见内容已绘制到内部位图；`false` 表示整帧完全透明（调用方可直接输出全零字节）。
     */
    fun renderFrame(nowMillis: Long): Boolean {
        check(!closed) { "DanmakuOverlayRenderer already closed" }
        val effectiveNow = nowMillis - appliedStyle.offsetMillis

        val activeSc = if (hasSuperChats) {
            SuperChatLogic.activeSuperChats(scItems, effectiveNow, maxCount = 3)
        } else {
            emptyList()
        }

        if (isChatStreamMode) {
            val visibleChat = if (chatItems.isNotEmpty()) {
                DanmakuChatLayout.visibleChatWindow(
                    sortedItems = chatItems,
                    nowMillis = effectiveNow,
                    windowMillis = chatMetrics.windowMillis,
                    maxItems = chatMetrics.maxItems,
                )
            } else {
                emptyList()
            }
            evictInactiveChatEntries(visibleChat)
            if (visibleChat.isEmpty() && activeSc.isEmpty()) return false

            frameCanvas.clear(0)
            if (visibleChat.isNotEmpty()) drawChatStream(frameCanvas, effectiveNow, visibleChat)
            if (activeSc.isNotEmpty()) drawSuperChatCards(frameCanvas, activeSc)
            return true
        }

        val activeGifts = if (hasGiftBanners) GiftBannerLogic.activeBanners(giftBanners, effectiveNow) else emptyList()
        evictInactiveGiftCards(activeGifts)

        val currentTrack = track
        var hasVisibleDanmaku = false
        if (currentTrack != null) {
            val from = effectiveNow - travelMillis
            currentTrack.forEachVisible(from, effectiveNow) {
                hasVisibleDanmaku = true
            }
        }

        if (activeSprites.isNotEmpty()) evictExpiredSprites(effectiveNow)
        if (!hasVisibleDanmaku && activeSc.isEmpty() && activeGifts.isEmpty()) return false

        frameCanvas.clear(0)

        if (currentTrack != null && hasVisibleDanmaku) {
            val from = effectiveNow - travelMillis
            currentTrack.forEachVisible(from, effectiveNow) { i ->
                val x = currentTrack.xAt(i, effectiveNow, 0f, safeVideoWidth.toFloat())
                val y = topMargin + currentTrack.laneAt(i) * laneHeight
                val sprite = activeSprites.getOrPut(i) { renderSprite(currentTrack, i) }
                frameCanvas.drawImage(sprite.image, x - sprite.padPx, y - sprite.padPx, imagePaint)
            }
        }

        if (activeSc.isNotEmpty()) drawSuperChatCards(frameCanvas, activeSc)
        if (activeGifts.isNotEmpty()) drawGiftBanners(frameCanvas, activeGifts)

        return true
    }

    /** 仅用于单测校验离屏渲染像素结果。 */
    internal fun snapshotPixels(nowMillis: Long): ByteArray {
        val hasContent = renderFrame(nowMillis)
        if (!hasContent) return ByteArray(frameBytes)
        return frameBitmap.readPixels(frameImageInfo, rowBytes, 0, 0)
            ?: throw IllegalStateException("Skia 帧缓冲回读失败")
    }

    /** 将 [nowMillis] 时刻的 BGRA 帧写入输出流（按 ~256KB 条带分块回读写出，避开 G1 大对象分配）。 */
    fun writeFrameTo(output: OutputStream, nowMillis: Long) {
        val hasContent = renderFrame(nowMillis)
        if (!hasContent) {
            var remaining = frameBytes
            while (remaining > 0) {
                val n = min(remaining, zeroChunk.size)
                output.write(zeroChunk, 0, n)
                remaining -= n
            }
            return
        }
        var y = 0
        while (y < overlayHeight) {
            val rows = min(stripRows, overlayHeight - y)
            val info = if (rows == stripRows) fullStripInfo else tailStripInfo!!
            val chunk = frameBitmap.readPixels(info, rowBytes, 0, y)
                ?: throw IllegalStateException("Skia 帧缓冲回读失败（y=$y, rows=$rows）")
            output.write(chunk)
            y += rows
        }
    }

    private fun renderSprite(track: DanmakuTrack, index: Int): CachedSprite {
        val itemWidth = track.widthAt(index).coerceAtLeast(1f)
        val bandHeight = track.laneSpanAt(index) * laneHeight
        val itemHeight = maxOf(bandHeight, sampleLineHeight, track.heightAt(index))
        val spriteW = ceil(itemWidth + spritePad * 2f).toInt().coerceAtLeast(1)
        val spriteH = ceil(itemHeight + spritePad * 2f).toInt().coerceAtLeast(1)
        val argb = DanmakuExport.rgbFor(track.items[index].kind) or OPAQUE
        val textYOffset = DanmakuTrack.centeredOffsetInBand(bandHeight, sampleLineHeight)

        val surface = Surface.makeRaster(
            ImageInfo(spriteW, spriteH, ColorType.BGRA_8888, ColorAlphaType.PREMUL),
        )
        try {
            val canvas = surface.canvas
            canvas.clear(0)
            val segCount = track.segmentCountAt(index)
            for (s in 0 until segCount) {
                val segX = spritePad + track.segmentXAt(index, s, 0f)
                when (val seg = track.segmentAt(index, s)) {
                    is Segment.Text -> drawOutlinedText(canvas, seg.text, segX, spritePad + textYOffset, argb)
                    is Segment.Emote -> {
                        val emote = emoteImages[seg.url]
                        if (emote != null && emote.width > 0 && emote.height > 0) {
                            val emoteYOffset = DanmakuTrack.centeredOffsetInBand(bandHeight, seg.height)
                            val src = Rect.makeWH(emote.width.toFloat(), emote.height.toFloat())
                            val dst = Rect.makeXYWH(segX, spritePad + emoteYOffset, seg.width, seg.height)
                            val sampling = if (emote.width > seg.width * 2f || emote.height > seg.height * 2f) {
                                DOWNSCALE_SAMPLING
                            } else {
                                SamplingMode.MITCHELL
                            }
                            canvas.drawImageRect(emote, src, dst, sampling, spriteEmotePaint, true)
                        } else {
                            drawOutlinedText(canvas, seg.fallbackText, segX, spritePad + textYOffset, argb)
                        }
                    }
                }
            }
            return CachedSprite(surface.makeImageSnapshot(), spritePad)
        } finally {
            surface.close()
        }
    }

    private fun drawOutlinedText(canvas: Canvas, text: String, x: Float, y: Float, fillArgb: Int) {
        if (text.isEmpty()) return
        buildParagraph(text, fontSize, mediumFontStyle, strokePaint).use { p ->
            p.paint(canvas, x, y)
        }
        fillPaint.color = fillArgb
        buildParagraph(text, fontSize, mediumFontStyle, fillPaint).use { p ->
            p.paint(canvas, x, y)
        }
    }

    private fun resolveScAvatar(sc: DanmakuItem): SkiaImage? {
        val raw = sc.userFaceUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val direct = scAvatars[raw]?.takeIf { !it.isClosed && it.width > 0 && it.height > 0 }
        if (direct != null) return direct
        val norm = EmoteImages.normalizeAvatarUrl(raw) ?: return null
        return (scAvatars[norm] ?: ownedScAvatars?.images?.get(norm))
            ?.takeIf { !it.isClosed && it.width > 0 && it.height > 0 }
    }

    private fun drawSuperChatCards(canvas: Canvas, active: List<DanmakuItem>) {
        val metrics = DanmakuLayout.superChatMetricsFor(
            videoWidthPx = safeVideoWidth.toFloat(),
            videoHeightPx = safeVideoHeight.toFloat(),
            style = appliedStyle,
        )
        val scale = metrics.scale
        val occupiesBottomLeft = DanmakuLayout.superChatOccupiesBottomLeft(
            metrics,
            safeVideoWidth.toFloat(),
            safeVideoHeight.toFloat(),
        )
        val cardWidth = if (hasGiftBanners && occupiesBottomLeft) {
            metrics.cardWidth.coerceAtMost(safeVideoWidth * GiftBannerLogic.MAX_WIDTH_RATIO)
        } else metrics.cardWidth
        val xLeft = metrics.xLeft
        val yTopStart = metrics.yTopStart
        val yBottomStart = metrics.yBottomStart
        val stackDownwards = metrics.stackDownwards
        val cardGap = metrics.cardGap
        val headerH = metrics.headerHeight
        val bodyPadX = metrics.bodyPadX
        val bodyPadY = metrics.bodyPadY
        val corner = metrics.cornerRadius
        val borderW = metrics.borderWidth
        val avatarSize = metrics.avatarSize
        val avatarGap = metrics.avatarGap
        val cardFontSize = metrics.fontSizePx
        val lineHeight = metrics.lineHeightPx
        val userFontSize = metrics.headerUserFontSizePx
        val priceFontSize = metrics.headerPriceFontSizePx

        // active 按时间升序；向上堆叠时最新卡片贴底，向下堆叠时最新卡片贴顶，与 Compose/ASS 完全一致。
        var cursorBottom = yBottomStart
        var cursorTop = yTopStart
        for (sc in active.asReversed()) {
            val maxBodyW = (cardWidth - bodyPadX * 2f).coerceAtLeast(24f)
            val lines = DanmakuExport.wrapSuperChatBody(sc.text, maxBodyW) { s ->
                measureParagraph(s, cardFontSize, normalFontStyle).first
            }
            val bodyH = lines.size * lineHeight + bodyPadY * 2f
            val totalH = headerH + bodyH
            val cardTop = if (stackDownwards) {
                cursorTop.coerceAtMost((safeVideoHeight.toFloat() - totalH).coerceAtLeast(0f))
            } else {
                (cursorBottom - totalH).coerceAtLeast(0f)
            }
            val headerBottom = cardTop + headerH

            val tier = SuperChatLogic.tierColorsFor(sc.price)
            val headerArgb = tier.headerBg.toArgb()
            val bodyArgb = tier.bodyBg.toArgb()
            val borderArgb = tier.borderColor.toArgb()
            val userTextArgb = tier.headerUserText.toArgb()
            val priceTextArgb = tier.headerPriceText.toArgb()
            val bodyTextArgb = tier.bodyText.toArgb()
            val cardBounds = Rect.makeXYWH(xLeft, cardTop, cardWidth, totalH)
            val cardRRect = RRect.makeXYWH(xLeft, cardTop, cardWidth, totalH, corner)

            // 用户名 + 电池数先完成测宽（避免在 saveLayer 内额外状态切换）。
            val displayUser = sc.user.ifBlank { "观众" }
            val maxHeaderTextW = (cardWidth - bodyPadX * 2f - avatarSize - avatarGap).coerceAtLeast(16f)
            val userText = SuperChatLogic.ellipsizeText(displayUser, maxHeaderTextW) { s ->
                measureParagraph(s, userFontSize, mediumFontStyle).first
            }
            val batteryText = SuperChatLogic.formatBattery(sc.price)
            val avatarImg = resolveScAvatar(sc)

            // 整张 SC 卡片仅应用一次 style.opacity；窄画面或长字形也不能越出左侧分区。
            canvas.saveLayer(cardBounds, imagePaint)
            try {
                canvas.save()
                try {
                    canvas.clipRRect(cardRRect, true)

                    // 下半部分深色实体背景 + 上半部分浅色柔和顶栏
                    scBgPaint.mode = PaintMode.FILL
                    scBgPaint.color = bodyArgb
                    canvas.drawRect(Rect.makeXYWH(xLeft, cardTop, cardWidth, totalH), scBgPaint)
                    scBgPaint.color = headerArgb
                    canvas.drawRect(Rect.makeXYWH(xLeft, cardTop, cardWidth, headerH), scBgPaint)

                    // 左侧圆形头像（真实 face 裁切圆形，无 URL 或未加载时显示同色调首字圆形占位）
                    val avatarX = xLeft + bodyPadX
                    val avatarY = cardTop + (headerH - avatarSize) * 0.5f
                    val avatarRRect = RRect.makeXYWH(avatarX, avatarY, avatarSize, avatarSize, avatarSize * 0.5f)
                    canvas.save()
                    try {
                        canvas.clipRRect(avatarRRect, true)
                        if (avatarImg != null) {
                            val side = minOf(avatarImg.width, avatarImg.height).toFloat()
                            val src = Rect.makeXYWH(
                                (avatarImg.width - side) * 0.5f,
                                (avatarImg.height - side) * 0.5f,
                                side,
                                side,
                            )
                            val dst = Rect.makeXYWH(avatarX, avatarY, avatarSize, avatarSize)
                            val sampling = if (side > avatarSize * 2f) DOWNSCALE_SAMPLING else SamplingMode.MITCHELL
                            canvas.drawImageRect(avatarImg, src, dst, sampling, spriteEmotePaint, true)
                        } else {
                            scBgPaint.color = bodyArgb
                            canvas.drawRRect(avatarRRect, scBgPaint)
                            fillPaint.color = 0xFFFFFFFF.toInt()
                            buildParagraph(
                                SuperChatLogic.avatarInitial(displayUser),
                                avatarSize * 0.48f,
                                boldFontStyle,
                                fillPaint,
                            ).use { p ->
                                p.paint(
                                    canvas,
                                    avatarX + (avatarSize - p.maxIntrinsicWidth) * 0.5f,
                                    avatarY + (avatarSize - p.height) * 0.5f,
                                )
                            }
                        }
                    } finally {
                        canvas.restore()
                    }

                    // 头像右侧双行纵向排布：上行深灰青用户名，下行深黑加粗电池数
                    val headerTextX = avatarX + avatarSize + avatarGap
                    val lineGap = 1.5f * scale
                    fillPaint.color = userTextArgb
                    buildParagraph(userText, userFontSize, mediumFontStyle, fillPaint, maxHeaderTextW).use { pUser ->
                        fillPaint.color = priceTextArgb
                        buildParagraph(batteryText, priceFontSize, boldFontStyle, fillPaint, maxHeaderTextW).use { pPrice ->
                            val stackH = pUser.height + lineGap + pPrice.height
                            val stackTop = cardTop + (headerH - stackH) * 0.5f
                            pUser.paint(canvas, headerTextX, stackTop)
                            pPrice.paint(canvas, headerTextX, stackTop + pUser.height + lineGap)
                        }
                    }

                    // 正文多行（最多 2 行，白色）
                    fillPaint.color = bodyTextArgb
                    var lineY = headerBottom + bodyPadY * 0.85f
                    for (line in lines) {
                        buildParagraph(line, cardFontSize, normalFontStyle, fillPaint).use {
                            it.paint(canvas, xLeft + bodyPadX, lineY)
                        }
                        lineY += lineHeight
                    }

                    // 同色调圆角实线边框（先 clipRRect 再画 2 倍线宽，得到平滑内描边）
                    scBgPaint.mode = PaintMode.STROKE
                    scBgPaint.strokeWidth = borderW * 2f
                    scBgPaint.color = borderArgb
                    canvas.drawRRect(cardRRect, scBgPaint)
                } finally {
                    scBgPaint.mode = PaintMode.FILL
                    canvas.restore()
                }
            } finally {
                canvas.restore()
            }

            if (stackDownwards) {
                cursorTop = cardTop + totalH + cardGap
            } else {
                cursorBottom = cardTop - cardGap
            }
        }
    }

    private fun drawGiftBanners(canvas: Canvas, active: List<ActiveGiftBanner>) {
        val baseScale = (minOf(safeVideoWidth, safeVideoHeight) / 720f).coerceIn(0.6f, 2.5f) * appliedStyle.fontScale
        val cardWidth = (320f * baseScale).coerceAtMost(safeVideoWidth * GiftBannerLogic.MAX_WIDTH_RATIO)
        val scale = cardWidth / 320f
        val cardHeight = 54f * scale
        val xRight = safeVideoWidth * 0.975f
        val xLeft = xRight - cardWidth
        var bottom = safeVideoHeight * 0.96f
        for (banner in active.asReversed()) {
            val top = bottom - cardHeight
            if (top < 0f) break
            bottom = top - 6f * scale

            val progress = (banner.enterProgress * (1f - banner.exitProgress)).coerceIn(0f, 1f)
            val opacity = progress * progress * (3f - 2f * progress)
            val alpha = (255f * opacity * appliedStyle.opacity).roundToInt().coerceIn(0, 255)
            if (alpha == 0) continue
            val slide = (1f - opacity) * 18f * scale
            val card = activeGiftCards.getOrPut(banner.entry) {
                renderGiftCard(banner.entry, cardWidth, cardHeight, scale)
            }
            giftImagePaint.alpha = alpha
            canvas.save()
            try {
                // 动画也不能越过右侧安全边距或占用中间分区。
                canvas.clipRect(Rect.makeXYWH(xLeft, top, cardWidth, cardHeight), true)
                canvas.drawImage(card, xLeft + slide, top, giftImagePaint)
            } finally {
                canvas.restore()
            }
        }
    }

    private fun renderGiftCard(entry: GiftBannerEntry, width: Float, height: Float, scale: Float): SkiaImage {
        val info = ImageInfo(ceil(width).toInt(), ceil(height).toInt(), ColorType.BGRA_8888, ColorAlphaType.PREMUL)
        val colors = GiftBannerLogic.tierColorsFor(entry.priceYuan, entry.guardLevel, entry.isSilver)
        val inkOnAccent = colors.containerBgArgb or OPAQUE
        val amount = GiftBannerLogic.formatYuan(entry.priceYuan, entry.isSilver, entry.guardLevel)
            .ifBlank { GiftBannerLogic.guardLabel(entry.guardLevel).orEmpty() }
        val amountSize = 13f * scale
        val pillPad = 8f * scale
        val pillHeight = 24f * scale
        val pillWidth = if (amount.isEmpty()) 0f else {
            (ceil(measureParagraph(amount, amountSize, boldFontStyle).first) + 2f * pillPad + 1f)
                .coerceAtMost(width * 0.35f)
        }
        val pillX = width - 9f * scale - pillWidth
        val textX = 54f * scale
        val textWidth = pillX - textX - (if (pillWidth > 0f) 8f * scale else 0f)

        return Surface.makeRaster(info).use { surface ->
            val canvas = surface.canvas
            canvas.clear(0)
            val shape = RRect.makeXYWH(0f, 0f, width, height, 12f * scale)
            Paint().use { paint ->
                paint.isAntiAlias = true
                paint.color = colors.containerBgArgb
                canvas.drawRRect(shape, paint)
                canvas.save()
                try {
                    canvas.clipRRect(shape, true)
                    paint.color = colors.accentBgArgb
                    canvas.drawRect(Rect.makeXYWH(0f, 0f, 4f * scale, height), paint)
                    paint.mode = PaintMode.STROKE
                    paint.strokeWidth = 2f * scale   // 裁掉外半侧描边后仍有一线边缘。
                    paint.color = colors.borderArgb
                    canvas.drawRRect(shape, paint)
                    paint.mode = PaintMode.FILL

                    val iconSide = 36f * scale
                    val iconBox = RRect.makeXYWH(9f * scale, (height - iconSide) / 2f, iconSide, iconSide, 8f * scale)
                    drawGiftIcon(canvas, entry, iconBox, paint, colors.accentBgArgb, inkOnAccent)

                    if (pillWidth > 0f) {
                        paint.color = colors.accentBgArgb
                        val pillTop = (height - pillHeight) / 2f
                        canvas.drawRRect(RRect.makeXYWH(pillX, pillTop, pillWidth, pillHeight, pillHeight / 2f), paint)
                        fillPaint.color = inkOnAccent
                        buildParagraph(amount, amountSize, boldFontStyle, fillPaint, pillWidth - 2f * pillPad).use { label ->
                            val x = pillX + (pillWidth - label.longestLine) / 2f
                            label.paint(canvas, x, (height - label.height) / 2f)
                        }
                    }

                    fillPaint.color = colors.subText.toArgb()
                    buildParagraph(entry.giftBannerHeading(), 12.5f * scale, mediumFontStyle, fillPaint, textWidth).use {
                        it.paint(canvas, textX, 8f * scale)
                    }
                    drawGiftName(canvas, entry, textX, 26f * scale, textWidth, scale, colors.text.toArgb())
                } finally {
                    canvas.restore()
                }
            }
            surface.makeImageSnapshot()
        }
    }

    private fun drawGiftIcon(canvas: Canvas, entry: GiftBannerEntry, box: RRect, paint: Paint, accent: Int, ink: Int) {
        val icon = entry.iconUrl?.let { giftIconImages[it] }?.takeIf { it.width > 0 && it.height > 0 }
        paint.color = if (icon != null) (accent and 0xFFFFFF) or 0x40000000 else accent
        canvas.drawRRect(box, paint)
        canvas.save()
        try {
            canvas.clipRRect(box, true)
            if (icon != null) {
                val fit = minOf(box.width / icon.width, box.height / icon.height)
                val w = icon.width * fit
                val h = icon.height * fit
                val src = Rect.makeWH(icon.width.toFloat(), icon.height.toFloat())
                val dst = Rect.makeXYWH(box.left + (box.width - w) / 2f, box.top + (box.height - h) / 2f, w, h)
                // 图标先满不透明绘入横幅缓存，整卡合成时才应用一次 style.opacity。
                canvas.drawImageRect(icon, src, dst, SamplingMode.MITCHELL, spriteEmotePaint, true)
            } else {
                val symbol = if (entry.kind == DanmakuKind.MEMBER) "舰" else {
                    val name = entry.giftName.trim().ifEmpty { "礼" }
                    name.substring(0, name.offsetByCodePoints(0, 1))
                }
                fillPaint.color = ink
                buildParagraph(symbol, box.height * 0.52f, boldFontStyle, fillPaint).use { label ->
                    label.paint(canvas, box.left + (box.width - label.maxIntrinsicWidth) / 2f, box.top + (box.height - label.height) / 2f)
                }
            }
        } finally {
            canvas.restore()
        }
    }

    private fun drawGiftName(canvas: Canvas, entry: GiftBannerEntry, x: Float, y: Float, width: Float, scale: Float, argb: Int) {
        val size = 15f * scale
        val gap = 5f * scale
        val quantity = "×${entry.count}"
        val quantityWidth = minOf(ceil(measureParagraph(quantity, size, boldFontStyle).first) + 1f, width)
        fillPaint.color = argb
        var quantityX = x
        val nameWidth = width - quantityWidth - gap
        if (nameWidth > 0f) {
            val name = entry.giftName.replace('\n', ' ').replace('\r', ' ')
            buildParagraph(name, size, boldFontStyle, fillPaint, nameWidth).use { label ->
                label.paint(canvas, x, y)
                quantityX += label.longestLine.coerceAtMost(nameWidth) + gap
            }
        }
        buildParagraph(quantity, size, boldFontStyle, fillPaint, quantityWidth).use { it.paint(canvas, quantityX, y) }
    }

    private fun drawChatStream(canvas: Canvas, nowMillis: Long, visible: List<DanmakuItem>) {
        if (visible.isEmpty()) return
        val entries = visible.map { item -> activeChatEntries.getOrPut(item) { renderChatEntry(item) } }
        val newest = visible.last()
        val newestEntry = entries.last()
        val pushDownPx = DanmakuChatLayout.computeEnterPushPx(
            newestItemAtMillis = newest.atMillis,
            nowMillis = nowMillis,
            enterAnimMillis = chatMetrics.enterAnimMillis,
            newestSlotHeightPx = newestEntry.logicalHeight + chatMetrics.itemGapPx,
            animStyle = chatMetrics.enterAnimStyle,
        )
        val bleed = maxOf((chatMetrics.outlineWidthPx * 1.5f).coerceAtLeast(4f), 6f)

        // 统一面板外框先在外部按 overall opacity 绘制，避免顶部消息渐隐侵蚀面板圆角与高光微边框
        if (chatMetrics.chatStyle == DanmakuChatStyle.PANEL && chatMetrics.bgOpacity > 0.01f) {
            val panelRect = Rect.makeXYWH(
                chatMetrics.panelLeft - 2f,
                chatMetrics.panelTop - 2f,
                chatMetrics.columnWidth + 4f,
                chatMetrics.panelHeight + 4f,
            )
            canvas.saveLayer(panelRect, imagePaint)
            try {
                val r = chatMetrics.cornerRadiusPx
                val shape = RRect.makeXYWH(
                    chatMetrics.panelLeft,
                    chatMetrics.panelTop,
                    chatMetrics.columnWidth,
                    chatMetrics.panelHeight,
                    r,
                )
                val bgA = (chatMetrics.bgOpacity * 255f).roundToInt().coerceIn(0, 255)
                chatGiftBgPaint.color = (bgA shl 24) or 0x0B0E14
                canvas.drawRRect(shape, chatGiftBgPaint)
                val rimA = ((chatMetrics.bgOpacity * 0.16f).coerceIn(0.04f, 0.11f) * 255f).roundToInt().coerceIn(0, 255)
                chatStrokeBorderPaint.color = (rimA shl 24) or 0xFFFFFF
                chatStrokeBorderPaint.strokeWidth = 0.8f
                canvas.drawRRect(shape, chatStrokeBorderPaint)
            } finally {
                canvas.restore()
            }
        }

        val innerHeight = (chatInnerBottom - chatInnerTop).coerceAtLeast(1f)
        val popRightExtra = if (chatMetrics.enterAnimStyle == DanmakuChatEnterAnim.POP && chatMetrics.chatStyle != DanmakuChatStyle.PANEL) {
            (chatInnerColumnWidth * 0.04f).coerceIn(4f, 28f)
        } else {
            0f
        }
        val layerLeft = (chatInnerLeft - bleed).coerceAtLeast(0f)
        val layerRight = (chatInnerLeft + chatInnerColumnWidth + bleed + popRightExtra).coerceAtMost(overlayWidth.toFloat())
        val layerRect = Rect.makeXYWH(
            layerLeft,
            chatInnerTop,
            (layerRight - layerLeft).coerceAtLeast(1f),
            innerHeight + bleed,
        )
        canvas.saveLayer(layerRect, imagePaint)
        try {
            canvas.clipRect(layerRect, true)
            var cursorBottom = chatInnerBottom + pushDownPx
            for (i in visible.indices.reversed()) {
                val item = visible[i]
                val entry = entries[i]
                val itemTop = cursorBottom - entry.logicalHeight
                cursorBottom = itemTop - chatMetrics.itemGapPx
                if (itemTop + entry.logicalHeight <= chatInnerTop) break
                val tf = DanmakuChatLayout.computeEnterTransform(
                    itemAtMillis = item.atMillis,
                    nowMillis = nowMillis,
                    enterAnimMillis = chatMetrics.enterAnimMillis,
                    animStyle = chatMetrics.enterAnimStyle,
                    columnWidthPx = chatInnerColumnWidth,
                    itemHeightPx = entry.logicalHeight,
                )
                if (tf.alpha <= 0.004f) continue
                val paint = if (tf.alpha >= 0.999f) {
                    giftImagePaint
                } else {
                    chatEnterAlphaPaint.alpha = (tf.alpha * 255f).roundToInt().coerceIn(0, 255)
                    chatEnterAlphaPaint
                }
                val hasGeoTransform = abs(tf.offsetXPx) >= 0.05f ||
                    abs(tf.offsetYPx) >= 0.05f ||
                    abs(tf.scale - 1f) > 0.001f
                if (hasGeoTransform) {
                    canvas.save()
                    try {
                        canvas.translate(tf.offsetXPx, tf.offsetYPx)
                        if (abs(tf.scale - 1f) > 0.001f) {
                            val pivotX = chatInnerLeft + entry.logicalWidth * 0.25f
                            val pivotY = itemTop + entry.logicalHeight * 0.5f
                            canvas.translate(pivotX, pivotY)
                            canvas.scale(tf.scale, tf.scale)
                            canvas.translate(-pivotX, -pivotY)
                        }
                        canvas.drawImage(
                            entry.image,
                            chatInnerLeft - entry.bleedX,
                            itemTop - entry.bleedY,
                            paint,
                        )
                    } finally {
                        canvas.restore()
                    }
                } else {
                    canvas.drawImage(
                        entry.image,
                        chatInnerLeft - entry.bleedX,
                        itemTop - entry.bleedY,
                        paint,
                    )
                }
            }
            val fadePaint = chatFadePaint
            if (fadePaint != null && chatMetrics.fadeHeightPx > 1f) {
                canvas.drawRect(
                    Rect.makeXYWH(layerRect.left, chatInnerTop, layerRect.width, chatMetrics.fadeHeightPx),
                    fadePaint,
                )
            }
        } finally {
            canvas.restore()
        }
    }

    private fun renderChatEntry(item: DanmakuItem): CachedChatEntry {
        val isGift = DanmakuChatLayout.isGiftOrMemberEvent(item, sessionPlatform)
        val giftDisplay = if (isGift) DanmakuChatLayout.resolveGiftDisplay(item) else null
        val padX = if (isGift) (chatMetrics.messageFontSizePx * 0.56f).coerceIn(7f, 20f) else chatMetrics.bubblePadXPx
        val padY = if (isGift) (chatMetrics.messageFontSizePx * 0.36f).coerceIn(4.5f, 14f) else chatMetrics.bubblePadYPx

        val avatarSpec = if (chatMetrics.showAvatar) {
            DanmakuChatLayout.resolveChatAvatar(item, isGift = isGift, giftAccentArgb = giftDisplay?.accentArgb)
        } else {
            null
        }
        val avatarReserve = if (avatarSpec != null) chatMetrics.avatarSizePx + chatMetrics.avatarGapPx else 0f
        val textColumnMaxW = (chatInnerColumnWidth - padX * 2f - avatarReserve).coerceAtLeast(chatMetrics.messageFontSizePx * 2f)

        val medalSpec = if (chatMetrics.showMedal && !isGift) DanmakuChatLayout.resolveMedalDisplay(item) else null
        val medalPadX = (chatMetrics.medalFontSizePx * 0.42f).coerceIn(3.5f, 9f)
        val medalPadY = (chatMetrics.medalFontSizePx * 0.16f).coerceIn(1.2f, 4f)
        val medalGap = if (medalSpec != null) (chatMetrics.messageFontSizePx * 0.30f).coerceIn(4f, 9f) else 0f

        val userText = when {
            giftDisplay != null -> giftDisplay.userLine
            chatMetrics.showUser -> DanmakuChatLayout.resolveChatUserDisplay(item)
            else -> null
        }
        val userColor = when {
            giftDisplay != null -> giftDisplay.accentArgb or OPAQUE
            else -> DanmakuChatLayout.userColorArgbFor(item)
        }
        val bodyText = giftDisplay?.bodyLine ?: item.text.trim()
        val hasResolvedEmotes = giftDisplay == null &&
            item.emotes.isNotEmpty() &&
            item.emotes.values.any { spec ->
                val img = emoteImages[spec.url]
                img != null && !img.isClosed && img.width > 0 && img.height > 0
            }
        val useCompact = !isGift && chatMetrics.chatLayout == DanmakuChatLayoutMode.COMPACT
        val strongOutline = chatMetrics.useStrongOutline && !isGift

        var medalPara: Paragraph? = null
        var medalW = 0f
        var medalH = 0f
        var userStrokePara: Paragraph? = null
        var userFillPara: Paragraph? = null
        var pureBodyStrokePara: Paragraph? = null
        var pureBodyFillPara: Paragraph? = null
        var richLines: List<ChatBodyLine> = emptyList()
        var compactPrefixW = 0f

        try {
            if (medalSpec != null) {
                fillPaint.color = medalSpec.textArgb
                medalPara = buildParagraph(
                    text = medalSpec.label,
                    sizePx = chatMetrics.medalFontSizePx,
                    fontStyle = chatUserFontStyle,
                    foreground = fillPaint,
                    layoutWidth = (textColumnMaxW * 0.45f).coerceAtLeast(12f),
                    maxLines = 1,
                )
                val intrinsicW = medalPara.longestLine.coerceAtMost(textColumnMaxW * 0.45f)
                medalW = intrinsicW + medalPadX * 2f
                medalH = medalPara.height + medalPadY * 2f
            }

            val contentHeight: Float
            val contentActualWidth: Float

            if (useCompact) {
                val medalPrefixW = if (medalSpec != null) medalW + medalGap else 0f
                if (!hasResolvedEmotes) {
                    if (strongOutline) {
                        pureBodyStrokePara = buildCompactChatParagraph(
                            medalReserveW = medalPrefixW,
                            medalReserveH = medalH,
                            userText = userText,
                            userColor = CHAT_OUTLINE_ARGB,
                            bodyText = bodyText,
                            bodyColor = CHAT_OUTLINE_ARGB,
                            strokePaint = chatBodyStrokePaint,
                            layoutWidth = textColumnMaxW,
                            maxLines = chatMetrics.maxLines,
                        )
                    }
                    pureBodyFillPara = buildCompactChatParagraph(
                        medalReserveW = medalPrefixW,
                        medalReserveH = medalH,
                        userText = userText,
                        userColor = userColor,
                        bodyText = bodyText,
                        bodyColor = 0xFFFFFFFF.toInt(),
                        strokePaint = null,
                        layoutWidth = textColumnMaxW,
                        maxLines = chatMetrics.maxLines,
                    )
                    contentActualWidth = maxOf(pureBodyFillPara.longestLine, medalPrefixW).coerceAtMost(textColumnMaxW)
                    contentHeight = maxOf(pureBodyFillPara.height, medalH, chatBodyLineHeight)
                    compactPrefixW = medalPrefixW
                } else {
                    val userPrefixStr = userText?.let { "$it：" }
                    var userPrefixW = 0f
                    if (userPrefixStr != null) {
                        val maxNameW = (textColumnMaxW - medalPrefixW - chatMetrics.messageFontSizePx * 2f).coerceAtLeast(16f)
                        if (strongOutline) {
                            userStrokePara = buildParagraph(
                                text = userPrefixStr,
                                sizePx = chatMetrics.messageFontSizePx,
                                fontStyle = chatUserFontStyle,
                                foreground = chatBodyStrokePaint,
                                layoutWidth = maxNameW,
                                maxLines = 1,
                            )
                        }
                        fillPaint.color = userColor
                        userFillPara = buildParagraph(
                            text = userPrefixStr,
                            sizePx = chatMetrics.messageFontSizePx,
                            fontStyle = chatUserFontStyle,
                            foreground = fillPaint,
                            layoutWidth = maxNameW,
                            maxLines = 1,
                        )
                        userPrefixW = userFillPara.longestLine.coerceAtMost(maxNameW)
                    }
                    compactPrefixW = medalPrefixW + userPrefixW
                    richLines = DanmakuChatLayout.layoutChatBodyRuns(
                        text = bodyText,
                        emotes = item.emotes,
                        maxWidthPx = textColumnMaxW,
                        fontSizePx = chatMetrics.messageFontSizePx,
                        lineHeightPx = chatBodyLineHeight,
                        emoteImagesAvailable = { url ->
                            emoteImages[url]
                                ?.takeIf { !it.isClosed && it.width > 0 && it.height > 0 }
                                ?.let { it.width.toFloat() to it.height.toFloat() }
                        },
                        measureTextWidth = ::measureChatTextWidth,
                        maxLines = chatMetrics.maxLines,
                        firstLineOffsetPx = compactPrefixW,
                    )
                    val firstW = (richLines.firstOrNull()?.width ?: 0f) + compactPrefixW
                    val restW = richLines.drop(1).maxOfOrNull { it.width } ?: 0f
                    contentActualWidth = maxOf(firstW, restW).coerceAtMost(textColumnMaxW)
                    contentHeight = maxOf(
                        richLines.sumOf { it.height.toDouble() }.toFloat().coerceAtLeast(chatBodyLineHeight),
                        medalH,
                    )
                }
            } else {
                val headerAvailW = (textColumnMaxW - medalW - medalGap).coerceAtLeast(16f)
                if (userText != null) {
                    if (strongOutline) {
                        userStrokePara = buildParagraph(
                            text = userText,
                            sizePx = chatMetrics.userFontSizePx,
                            fontStyle = chatUserFontStyle,
                            foreground = chatUserStrokePaint,
                            layoutWidth = headerAvailW,
                            maxLines = 1,
                        )
                    }
                    fillPaint.color = userColor
                    userFillPara = buildParagraph(
                        text = userText,
                        sizePx = chatMetrics.userFontSizePx,
                        fontStyle = chatUserFontStyle,
                        foreground = fillPaint,
                        layoutWidth = headerAvailW,
                        maxLines = 1,
                    )
                }
                val userW = userFillPara?.longestLine?.coerceAtMost(headerAvailW) ?: 0f
                val headerWidth = medalW + (if (medalSpec != null && userFillPara != null) medalGap else 0f) + userW
                val headerHeight = maxOf(medalH, userFillPara?.height ?: 0f)

                val bodyHeight: Float
                val bodyActualW: Float
                if (!hasResolvedEmotes) {
                    if (strongOutline) {
                        pureBodyStrokePara = buildParagraph(
                            text = bodyText,
                            sizePx = chatMetrics.messageFontSizePx,
                            fontStyle = chatBodyFontStyle,
                            foreground = chatBodyStrokePaint,
                            layoutWidth = textColumnMaxW,
                            maxLines = chatMetrics.maxLines,
                        )
                    }
                    fillPaint.color = 0xFFFFFFFF.toInt()
                    pureBodyFillPara = buildParagraph(
                        text = bodyText,
                        sizePx = chatMetrics.messageFontSizePx,
                        fontStyle = chatBodyFontStyle,
                        foreground = fillPaint,
                        layoutWidth = textColumnMaxW,
                        maxLines = chatMetrics.maxLines,
                    )
                    bodyHeight = pureBodyFillPara.height.coerceAtLeast(chatBodyLineHeight)
                    bodyActualW = pureBodyFillPara.longestLine.coerceAtMost(textColumnMaxW)
                } else {
                    richLines = DanmakuChatLayout.layoutChatBodyRuns(
                        text = bodyText,
                        emotes = item.emotes,
                        maxWidthPx = textColumnMaxW,
                        fontSizePx = chatMetrics.messageFontSizePx,
                        lineHeightPx = chatBodyLineHeight,
                        emoteImagesAvailable = { url ->
                            emoteImages[url]
                                ?.takeIf { !it.isClosed && it.width > 0 && it.height > 0 }
                                ?.let { it.width.toFloat() to it.height.toFloat() }
                        },
                        measureTextWidth = ::measureChatTextWidth,
                        maxLines = chatMetrics.maxLines,
                    )
                    bodyHeight = richLines.sumOf { it.height.toDouble() }.toFloat().coerceAtLeast(chatBodyLineHeight)
                    bodyActualW = (richLines.maxOfOrNull { it.width } ?: 0f).coerceAtMost(textColumnMaxW)
                }
                val gapBetween = if (headerHeight > 0f) chatMetrics.lineGapPx else 0f
                contentHeight = headerHeight + gapBetween + bodyHeight
                contentActualWidth = maxOf(headerWidth, bodyActualW)
            }

            val innerHeight = maxOf(contentHeight, if (avatarSpec != null) chatMetrics.avatarSizePx else 0f)
            val totalHeight = (padY * 2f + innerHeight).coerceAtLeast(1f)
            val adaptiveBubbleW = (padX * 2f + avatarReserve + contentActualWidth + 1.5f)
                .coerceIn(
                    minOf(chatInnerColumnWidth, padX * 2f + avatarReserve + chatMetrics.messageFontSizePx * 2f),
                    chatInnerColumnWidth,
                )
            val bubbleW = if (isGift || chatMetrics.chatStyle == DanmakuChatStyle.PANEL) chatInnerColumnWidth else adaptiveBubbleW
            val bleed = maxOf((chatMetrics.outlineWidthPx * 1.5f).coerceAtLeast(4f), 6f)
            val surfW = ceil(bubbleW + bleed * 2f).toInt().coerceAtLeast(1)
            val surfH = ceil(totalHeight + bleed * 2f).toInt().coerceAtLeast(1)

            val image = Surface.makeRaster(
                ImageInfo(surfW, surfH, ColorType.BGRA_8888, ColorAlphaType.PREMUL),
            ).use { surface ->
                val canvas = surface.canvas
                canvas.clear(0)
                val radiusPx = if (isGift) chatMetrics.cornerRadiusPx.coerceIn(6f, 14f) else chatMetrics.cornerRadiusPx

                if (giftDisplay != null) {
                    val shape = RRect.makeXYWH(bleed, bleed, bubbleW, totalHeight, radiusPx)
                    val baseA = (maxOf(0.54f, chatMetrics.bgOpacity.coerceIn(0.45f, 0.80f)) * 255f).roundToInt().coerceIn(0, 255)
                    val rgb = giftDisplay.bgArgb and 0x00FFFFFF
                    chatGiftBgPaint.color = (baseA shl 24) or rgb
                    canvas.drawRRect(shape, chatGiftBgPaint)
                    chatStrokeBorderPaint.color = (0x3D shl 24) or (giftDisplay.accentArgb and 0x00FFFFFF)
                    chatStrokeBorderPaint.strokeWidth = 0.8f
                    canvas.drawRRect(shape, chatStrokeBorderPaint)

                    val barInset = (totalHeight * 0.16f).coerceIn(3f, 6f)
                    chatGiftBgPaint.color = (0xD9 shl 24) or (giftDisplay.accentArgb and 0x00FFFFFF)
                    canvas.drawRRect(
                        RRect.makeXYWH(bleed + 1.5f, bleed + barInset, 2.5f, (totalHeight - barInset * 2f).coerceAtLeast(4f), 1.5f),
                        chatGiftBgPaint,
                    )
                } else if (chatMetrics.chatStyle == DanmakuChatStyle.BUBBLE && chatMetrics.bgOpacity > 0.01f) {
                    val shape = RRect.makeXYWH(bleed, bleed, bubbleW, totalHeight, radiusPx)
                    val bgA = (chatMetrics.bgOpacity * 255f).roundToInt().coerceIn(0, 255)
                    chatGiftBgPaint.color = (bgA shl 24) or 0x0C0F15
                    canvas.drawRRect(shape, chatGiftBgPaint)

                    val rimA = ((chatMetrics.bgOpacity * 0.16f).coerceIn(0.04f, 0.11f) * 255f).roundToInt().coerceIn(0, 255)
                    chatStrokeBorderPaint.color = (rimA shl 24) or 0xFFFFFF
                    chatStrokeBorderPaint.strokeWidth = 0.75f
                    canvas.drawRRect(shape, chatStrokeBorderPaint)
                }

                var contentX = bleed + padX
                val contentTop = bleed + padY

                if (avatarSpec != null) {
                    val avatarSize = chatMetrics.avatarSizePx
                    val avatarY = if (useCompact || (!isGift && userFillPara == null && medalSpec == null)) {
                        contentTop + ((innerHeight - avatarSize) * 0.5f).coerceAtLeast(0f)
                    } else {
                        contentTop + 1f
                    }
                    drawSkiaChatAvatar(canvas, avatarSpec, contentX, avatarY, avatarSize)
                    contentX += avatarSize + chatMetrics.avatarGapPx
                }

                if (useCompact) {
                    if (medalSpec != null && medalPara != null) {
                        val mTop = contentTop + ((chatMetrics.messageFontSizePx * 1.18f - medalH) * 0.5f).coerceAtLeast(0f)
                        drawSkiaMedalPill(canvas, medalSpec, medalPara, contentX, mTop, medalW, medalH)
                    }
                    if (pureBodyFillPara != null) {
                        pureBodyStrokePara?.paint(canvas, contentX, contentTop)
                        pureBodyFillPara.paint(canvas, contentX, contentTop)
                    } else {
                        var firstX = contentX
                        if (medalSpec != null) firstX += medalW + medalGap
                        if (userFillPara != null) {
                            val firstH = richLines.firstOrNull()?.height ?: userFillPara.height
                            val uTop = contentTop + ((firstH - userFillPara.height) * 0.5f).coerceAtLeast(0f)
                            userStrokePara?.paint(canvas, firstX, uTop)
                            userFillPara.paint(canvas, firstX, uTop)
                        }
                        drawSkiaChatRichLines(canvas, richLines, contentX, contentTop, compactPrefixW, strongOutline)
                    }
                } else {
                    var contentY = contentTop
                    val headerHeight = maxOf(medalH, userFillPara?.height ?: 0f)
                    if (headerHeight > 0f) {
                        var hx = contentX
                        if (medalSpec != null && medalPara != null) {
                            val mTop = contentY + (headerHeight - medalH) * 0.5f
                            drawSkiaMedalPill(canvas, medalSpec, medalPara, hx, mTop, medalW, medalH)
                            hx += medalW + medalGap
                        }
                        if (userFillPara != null) {
                            val uTop = contentY + (headerHeight - userFillPara.height) * 0.5f
                            userStrokePara?.paint(canvas, hx, uTop)
                            userFillPara.paint(canvas, hx, uTop)
                        }
                        contentY += headerHeight + chatMetrics.lineGapPx
                    }

                    if (pureBodyFillPara != null) {
                        pureBodyStrokePara?.paint(canvas, contentX, contentY)
                        pureBodyFillPara.paint(canvas, contentX, contentY)
                    } else {
                        drawSkiaChatRichLines(canvas, richLines, contentX, contentY, 0f, strongOutline)
                    }
                }
                surface.makeImageSnapshot()
            }
            return CachedChatEntry(
                image = image,
                bleedX = bleed,
                bleedY = bleed,
                logicalWidth = bubbleW,
                logicalHeight = totalHeight,
            )
        } finally {
            runCatching { medalPara?.close() }
            runCatching { userStrokePara?.close() }
            runCatching { userFillPara?.close() }
            runCatching { pureBodyStrokePara?.close() }
            runCatching { pureBodyFillPara?.close() }
        }
    }

    private fun buildCompactChatParagraph(
        medalReserveW: Float,
        medalReserveH: Float,
        userText: String?,
        userColor: Int,
        bodyText: String,
        bodyColor: Int,
        strokePaint: Paint?,
        layoutWidth: Float,
        maxLines: Int,
    ): Paragraph {
        fun createSegmentPaint(fillArgb: Int): Paint = Paint().apply {
            isAntiAlias = true
            if (strokePaint != null) {
                mode = strokePaint.mode
                strokeWidth = strokePaint.strokeWidth
                strokeJoin = strokePaint.strokeJoin
                color = strokePaint.color
            } else {
                mode = PaintMode.FILL
                color = fillArgb
            }
        }
        var uPaint: Paint? = null
        var bPaint: Paint? = null
        var uStyle: TextStyle? = null
        var bStyle: TextStyle? = null
        try {
            if (userText != null) {
                uPaint = createSegmentPaint(userColor)
                uStyle = TextStyle().apply {
                    setFontFamilies(preferredFontFamilies)
                    setFontSize(chatMetrics.messageFontSizePx)
                    setFontStyle(chatUserFontStyle)
                    setForeground(uPaint)
                }
            }
            bPaint = createSegmentPaint(bodyColor)
            bStyle = TextStyle().apply {
                setFontFamilies(preferredFontFamilies)
                setFontSize(chatMetrics.messageFontSizePx)
                setFontStyle(chatBodyFontStyle)
                setForeground(bPaint)
            }
            return ParagraphStyle().use { paraStyle ->
                paraStyle.maxLinesCount = maxLines.coerceAtLeast(1)
                paraStyle.ellipsis = "…"
                ParagraphBuilder(paraStyle, fontCollection).use { builder ->
                    if (medalReserveW > 0.5f) {
                        builder.addPlaceholder(
                            PlaceholderStyle(
                                medalReserveW,
                                medalReserveH.coerceAtLeast(1f),
                                PlaceholderAlignment.MIDDLE,
                                BaselineMode.ALPHABETIC,
                                0f,
                            ),
                        )
                    }
                    if (userText != null && uStyle != null) {
                        builder.pushStyle(uStyle)
                        builder.addText("$userText：")
                        builder.popStyle()
                    }
                    builder.pushStyle(bStyle)
                    builder.addText(bodyText)
                    builder.popStyle()
                    val para = builder.build()
                    try {
                        para.layout(layoutWidth)
                    } catch (t: Throwable) {
                        para.close()
                        throw t
                    }
                    para
                }
            }
        } finally {
            runCatching { uStyle?.close() }
            runCatching { bStyle?.close() }
            runCatching { uPaint?.close() }
            runCatching { bPaint?.close() }
        }
    }

    private fun drawSkiaChatAvatar(
        canvas: Canvas,
        spec: ChatAvatarSpec,
        left: Float,
        top: Float,
        sizePx: Float,
    ) {
        val radius = sizePx * 0.5f
        val cx = left + radius
        val cy = top + radius
        val avatarImg = spec.faceUrl?.let { url ->
            chatAvatars[url]?.takeIf { !it.isClosed && it.width > 0 && it.height > 0 }
                ?: scAvatars[url]?.takeIf { !it.isClosed && it.width > 0 && it.height > 0 }
        } ?: spec.uid.takeIf { it > 0L }?.let { uid ->
            chatAvatars[EmoteImages.chatAvatarUidKey(uid)]?.takeIf { !it.isClosed && it.width > 0 && it.height > 0 }
        }
        if (avatarImg != null) {
            Path().use { clip ->
                clip.addOval(Rect.makeXYWH(left, top, sizePx, sizePx))
                canvas.save()
                try {
                    canvas.clipPath(clip, true)
                    val srcSide = min(avatarImg.width, avatarImg.height).toFloat()
                    val srcL = (avatarImg.width - srcSide) * 0.5f
                    val srcT = (avatarImg.height - srcSide) * 0.5f
                    canvas.drawImageRect(
                        avatarImg,
                        Rect.makeXYWH(srcL, srcT, srcSide, srcSide),
                        Rect.makeXYWH(left, top, sizePx, sizePx),
                        SamplingMode.MITCHELL,
                        spriteEmotePaint,
                        true,
                    )
                } finally {
                    canvas.restore()
                }
            }
        } else {
            chatGiftBgPaint.color = (0xEB shl 24) or (spec.bgTopArgb and 0x00FFFFFF)
            canvas.drawCircle(cx, cy, radius, chatGiftBgPaint)
            val glyphSize = (sizePx * 0.46f).coerceIn(8f, 26f)
            fillPaint.color = 0xF0E5EAF2.toInt()
            buildParagraph(spec.glyph, glyphSize, boldFontStyle, fillPaint).use { gp ->
                val gx = left + (sizePx - gp.maxIntrinsicWidth) * 0.5f
                val gy = top + (sizePx - gp.height) * 0.5f
                gp.paint(canvas, gx, gy)
            }
        }
        chatStrokeBorderPaint.color = spec.ringArgb
        chatStrokeBorderPaint.strokeWidth = 0.8f
        canvas.drawCircle(cx, cy, (radius - 0.4f).coerceAtLeast(1f), chatStrokeBorderPaint)
    }

    private fun drawSkiaMedalPill(
        canvas: Canvas,
        spec: ChatMedalDisplay,
        para: Paragraph,
        left: Float,
        top: Float,
        widthPx: Float,
        heightPx: Float,
    ) {
        val r = (heightPx * 0.30f).coerceIn(3f, 6f)
        val shape = RRect.makeXYWH(left, top, widthPx, heightPx, r)
        chatGiftBgPaint.color = spec.bgArgb
        canvas.drawRRect(shape, chatGiftBgPaint)
        chatStrokeBorderPaint.color = spec.borderArgb
        chatStrokeBorderPaint.strokeWidth = 0.75f
        canvas.drawRRect(shape, chatStrokeBorderPaint)
        val textW = para.longestLine.coerceAtMost(widthPx)
        val tx = left + (widthPx - textW) * 0.5f
        val ty = top + (heightPx - para.height) * 0.5f
        para.paint(canvas, tx, ty)
    }

    private fun drawSkiaChatRichLines(
        canvas: Canvas,
        richLines: List<ChatBodyLine>,
        contentX: Float,
        startY: Float,
        firstLineOffsetPx: Float,
        strongOutline: Boolean,
    ) {
        var lineY = startY
        for ((lineIdx, line) in richLines.withIndex()) {
            var cursorX = contentX + if (lineIdx == 0) firstLineOffsetPx else 0f
            for (run in line.runs) {
                when (run) {
                    is ChatBodyRun.Text -> {
                        drawChatRichTextRun(canvas, run.text, cursorX, lineY, line.height, strongOutline)
                        cursorX += run.width
                    }
                    is ChatBodyRun.Emote -> {
                        val emote = emoteImages[run.url]?.takeIf { !it.isClosed && it.width > 0 && it.height > 0 }
                        if (emote != null) {
                            val eTop = lineY + (line.height - run.height) * 0.5f
                            val src = Rect.makeWH(emote.width.toFloat(), emote.height.toFloat())
                            val dst = Rect.makeXYWH(cursorX, eTop, run.width, run.height)
                            val sampling = if (emote.width > run.width * 2f || emote.height > run.height * 2f) {
                                DOWNSCALE_SAMPLING
                            } else {
                                SamplingMode.MITCHELL
                            }
                            canvas.drawImageRect(emote, src, dst, sampling, spriteEmotePaint, true)
                            cursorX += run.width
                        } else if (run.fallbackText.isNotEmpty()) {
                            val drawnW = drawChatRichTextRun(canvas, run.fallbackText, cursorX, lineY, line.height, strongOutline)
                            cursorX += drawnW
                        }
                    }
                }
            }
            lineY += line.height
        }
    }

    private fun drawChatRichTextRun(
        canvas: Canvas,
        text: String,
        x: Float,
        lineTopY: Float,
        lineHeight: Float,
        strongOutline: Boolean = chatMetrics.useStrongOutline,
    ): Float {
        if (text.isEmpty()) return 0f
        fillPaint.color = 0xFFFFFFFF.toInt()
        buildParagraph(text, chatMetrics.messageFontSizePx, chatBodyFontStyle, fillPaint).use { fillPara ->
            val textTop = lineTopY + (lineHeight - fillPara.height) * 0.5f
            if (strongOutline) {
                buildParagraph(text, chatMetrics.messageFontSizePx, chatBodyFontStyle, chatBodyStrokePaint).use { strokePara ->
                    strokePara.paint(canvas, x, textTop)
                }
            }
            fillPara.paint(canvas, x, textTop)
            return fillPara.maxIntrinsicWidth
        }
    }

    private fun measureChatTextWidth(text: String): Float {
        if (text.isEmpty()) return 0f
        return chatTextWidthCache.getOrPut(text) {
            measureParagraph(text, chatMetrics.messageFontSizePx, chatBodyFontStyle).first
        }
    }

    private fun measureDanmakuTextWidth(text: String): Float {
        if (text.isEmpty()) return 0f
        return textWidthCache.getOrPut(text) {
            measureParagraph(text, fontSize, mediumFontStyle).first
        }
    }

    private fun measureParagraph(text: String, sizePx: Float, fontStyle: FontStyle): Pair<Float, Float> {
        if (text.isEmpty()) return 0f to sizePx
        fillPaint.color = 0xFFFFFFFF.toInt()
        return buildParagraph(text, sizePx, fontStyle, fillPaint).use { p ->
            p.maxIntrinsicWidth to p.height
        }
    }

    private fun buildParagraph(
        text: String,
        sizePx: Float,
        fontStyle: FontStyle,
        foreground: Paint,
        layoutWidth: Float = Float.POSITIVE_INFINITY,
        maxLines: Int = 1,
    ): Paragraph = ParagraphStyle().use { paraStyle ->
        if (layoutWidth.isFinite()) {
            paraStyle.maxLinesCount = maxLines.coerceAtLeast(1)
            paraStyle.ellipsis = "…"
        }
        TextStyle().use { textStyle ->
            textStyle.setFontFamilies(preferredFontFamilies)
            textStyle.setFontSize(sizePx)
            textStyle.setFontStyle(fontStyle)
            textStyle.setForeground(foreground)
            ParagraphBuilder(paraStyle, fontCollection).use { builder ->
                builder.pushStyle(textStyle)
                builder.addText(text)
                builder.popStyle()
                val paragraph = builder.build()
                try {
                    paragraph.layout(layoutWidth)
                } catch (t: Throwable) {
                    paragraph.close()
                    throw t
                }
            }
        }
    }

    private fun evictExpiredSprites(nowMillis: Long) {
        val currentTrack = track ?: return
        val iter = activeSprites.entries.iterator()
        while (iter.hasNext()) {
            val (idx, sprite) = iter.next()
            val start = currentTrack.timeAt(idx)
            if (nowMillis > start + travelMillis || nowMillis < start - 1_000L) {
                runCatching { sprite.image.close() }
                iter.remove()
            }
        }
    }

    private fun evictInactiveGiftCards(active: List<ActiveGiftBanner>) {
        val iter = activeGiftCards.entries.iterator()
        while (iter.hasNext()) {
            val (entry, card) = iter.next()
            if (active.none { it.entry == entry }) {
                iter.remove()
                runCatching { card.close() }.onFailure { AppLog.w("DanmakuOverlayRenderer", "释放礼物横幅位图失败", it) }
            }
        }
    }

    private fun clearSprites() {
        activeSprites.values.forEach { runCatching { it.image.close() } }
        activeSprites.clear()
    }

    private fun evictInactiveChatEntries(visible: List<DanmakuItem>) {
        if (activeChatEntries.isEmpty()) return
        val activeSet = if (visible.isEmpty()) emptySet() else visible.toHashSet()
        val iter = activeChatEntries.entries.iterator()
        while (iter.hasNext()) {
            val (item, cached) = iter.next()
            if (item !in activeSet) {
                iter.remove()
                runCatching { cached.image.close() }
            }
        }
    }

    private fun clearChatEntries() {
        activeChatEntries.values.forEach { runCatching { it.image.close() } }
        activeChatEntries.clear()
    }

    override fun close() {
        if (closed) return
        closed = true
        clearSprites()
        clearChatEntries()
        evictInactiveGiftCards(emptyList())
        runCatching { frameCanvas.close() }
        runCatching { frameBitmap.close() }
        runCatching { strokePaint.close() }
        runCatching { chatUserStrokePaint.close() }
        runCatching { chatBodyStrokePaint.close() }
        runCatching { fillPaint.close() }
        runCatching { chatGiftBgPaint.close() }
        runCatching { spriteEmotePaint.close() }
        runCatching { imagePaint.close() }
        runCatching { scBgPaint.close() }
        runCatching { giftImagePaint.close() }.onFailure { AppLog.w("DanmakuOverlayRenderer", "释放礼物绘制画笔失败", it) }
        runCatching { chatEnterAlphaPaint.close() }
        runCatching { chatStrokeBorderPaint.close() }
        runCatching { chatFadePaint?.close() }
        runCatching { chatFadeShader?.close() }
        runCatching { fontCollection.close() }
        runCatching { ownedScAvatars?.close() }.onFailure { AppLog.w("DanmakuOverlayRenderer", "释放 SC 头像缓存失败", it) }
        // emoteImages、giftIconImages 与 scAvatars 由调用方管理，本渲染器只关闭自己创建的位图。
    }

    companion object {
        private const val OPAQUE = 0xFF shl 24
        private const val CHAT_OUTLINE_ARGB = 0xE0000000.toInt()
        private val BASE_OUTLINE_ARGB =
            ((DanmakuLayout.OUTLINE_ALPHA_FACTOR * 255f).roundToInt().coerceIn(0, 255)) shl 24
        private const val STREAM_CHUNK_BYTES = 256 * 1024
        private val DOWNSCALE_SAMPLING: SamplingMode = FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR)

        internal fun evenCeil(value: Int, maxValue: Int): Int {
            val clamped = value.coerceIn(2, maxValue.coerceAtLeast(2))
            val rounded = if (clamped % 2 == 0) clamped else (clamped + 1).coerceAtMost(maxValue)
            return if (rounded % 2 == 0) rounded else (rounded - 1).coerceAtLeast(2)
        }

        internal fun overlayFpsFor(videoFps: Double): Double =
            videoFps.takeIf { it in 1.0..120.0 }?.coerceAtMost(30.0) ?: 30.0

        internal fun formatOverlayFps(fps: Double): String =
            if (fps % 1.0 == 0.0) fps.toInt().toString()
            else String.format(Locale.US, "%.3f", fps)
    }
}

/** 推流线程与调用方共用的资源所有权令牌，确保 renderer 和表情图只被释放一次。 */
internal class DanmakuOverlayResourceOwner(
    private val resources: List<AutoCloseable>,
) : AutoCloseable {
    private val closed = AtomicBoolean(false)

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        var failure: Throwable? = null
        resources.forEach { resource ->
            try {
                resource.close()
            } catch (t: Throwable) {
                val previous = failure
                if (previous == null) failure = t else previous.addSuppressed(t)
            }
        }
        failure?.let { throw it }
    }
}

/**
 * 单次 FFmpeg 压制尝试的回环 TCP 透明帧推流会话。
 *
 * 复用 `FfmpegVideoSource` 已验证的 Windows 回环 TCP 架构：
 * - 先绑定 `127.0.0.1:0` 后再启动 FFmpeg，避免端口冲突；
 * - 取消或 FFmpeg 提前结束时 [close] 立即关闭 socket 与 serverSocket，无条件解除阻塞，不留孤儿线程。
 */
internal class DanmakuOverlayStreamSession(
    private val renderer: DanmakuOverlayRenderer,
    durationMillis: Long,
    videoFps: Double,
    private val resourceOwner: DanmakuOverlayResourceOwner,
) : AutoCloseable {

    val overlayFps: Double = DanmakuOverlayRenderer.overlayFpsFor(videoFps)
    private val totalFrames: Long =
        ceil(durationMillis.coerceAtLeast(1L) * overlayFps / 1000.0).toLong().coerceAtLeast(1L) + 2L

    private val server: ServerSocket = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).apply {
        soTimeout = 30_000
    }
    val port: Int = server.localPort

    @Volatile
    private var closed = false

    @Volatile
    private var clientSocket: Socket? = null

    @Volatile
    var streamFailure: Throwable? = null
        private set

    private val worker: Thread

    /** 供 FFmpeg 拼接在 `-i` 列表中的原始 BGRA 透明流输入参数。 */
    val inputArgs: List<String> = listOf(
        "-f", "rawvideo",
        "-pix_fmt", "bgra",
        "-video_size", "${renderer.overlayWidth}x${renderer.overlayHeight}",
        "-framerate", DanmakuOverlayRenderer.formatOverlayFps(overlayFps),
        "-i", "tcp://127.0.0.1:$port",
    )

    init {
        worker = try {
            thread(isDaemon = true, name = "ffmpeg-danmaku-overlay-$port") { runLoop() }
        } catch (t: Throwable) {
            // 启动失败时调用方仍持有 Skia 资源；这里负责关闭已绑定的监听端口。
            try {
                server.close()
            } catch (e: IOException) {
                t.addSuppressed(e)
            }
            throw t
        }
    }

    /** 构造 FFmpeg `overlay` 滤镜片段（显式指定 Skia 预乘 alpha 与 EOF 透传）。 */
    fun overlayFilter(baseLabel: String, overlayInputIndex: Int, outLabel: String): String =
        "$baseLabel[$overlayInputIndex:v]overlay=0:0:format=auto:alpha=premultiplied:eof_action=pass$outLabel"

    private fun runLoop() {
        var accepted: Socket? = null
        try {
            accepted = server.accept()
            if (closed) return
            clientSocket = accepted
            accepted.tcpNoDelay = true
            runCatching { accepted.sendBufferSize = 4 * 1024 * 1024 }
            val out = BufferedOutputStream(accepted.getOutputStream(), 1024 * 1024)
            for (frameIdx in 0L until totalFrames) {
                if (closed) break
                val nowMillis = Math.round(frameIdx * 1000.0 / overlayFps)
                renderer.writeFrameTo(out, nowMillis)
            }
            if (!closed) {
                out.flush()
            }
        } catch (e: SocketTimeoutException) {
            if (!closed) {
                streamFailure = e
                AppLog.w(TAG, "等待 FFmpeg 连接弹幕叠层端口 $port 超时")
            }
        } catch (e: IOException) {
            // FFmpeg 正常先到达主视频末尾（Broken pipe / Connection reset）或任务被取消属于预期路径
            if (!closed) {
                AppLog.i(TAG, "弹幕叠层推流结束（端口 $port）：${e.message}")
            }
        } catch (t: Throwable) {
            if (!closed) {
                streamFailure = t
                AppLog.w(TAG, "弹幕叠层推流异常（端口 $port）：${t.message}", t)
            }
        } finally {
            runCatching { accepted?.close() }
            runCatching { server.close() }
            try {
                resourceOwner.close()
            } catch (t: Throwable) {
                AppLog.w(TAG, "弹幕叠层资源清理失败：${t.message}", t)
            }
        }
    }

    /** 非阻塞通知推流终止并立即关停 socket，确保协程取消时瞬间解除阻塞。 */
    fun requestStop() {
        if (closed) return
        closed = true
        runCatching { clientSocket?.close() }
        runCatching { server.close() }
    }

    /** 关停推流并等待工作线程清理资源；超时返回 `false`，资源仍归工作线程所有。 */
    fun closeAndAwait(timeoutMs: Long = 5_000L): Boolean {
        requestStop()
        runCatching { worker.join(timeoutMs.coerceAtLeast(1L)) }
        return !worker.isAlive
    }

    override fun close() {
        closeAndAwait(2_000L)
    }

    private companion object {
        const val TAG = "DanmakuOverlayStream"
    }
}
