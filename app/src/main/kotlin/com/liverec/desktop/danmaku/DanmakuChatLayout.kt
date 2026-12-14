package com.liverec.desktop.danmaku

import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.platform.PlatformId
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToLong

/** 聊天流可视化缩放的 8 个拖拽手柄方位。 */
enum class ChatResizeHandle(val id: String) {
    TOP_LEFT("top_left"),
    TOP("top"),
    TOP_RIGHT("top_right"),
    RIGHT("right"),
    BOTTOM_RIGHT("bottom_right"),
    BOTTOM("bottom"),
    BOTTOM_LEFT("bottom_left"),
    LEFT("left"),
}

/**
 * 右侧透明悬浮聊天流相对视频画幅的统一几何与节奏参数（播放器、剪辑预览与 Skia 硬压制共用）。
 */
data class DanmakuChatMetrics(
    val panelLeft: Float,
    val panelTop: Float,
    val panelRight: Float,
    val panelBottom: Float,
    val columnWidth: Float,
    val panelHeight: Float,
    val messageFontSizePx: Float,
    val userFontSizePx: Float,
    val outlineWidthPx: Float,
    val itemGapPx: Float,
    val lineGapPx: Float,
    val fadeHeightPx: Float,
    val windowMillis: Long,
    val enterAnimMillis: Long,
    val fillAlpha: Float,
    val outlineAlpha: Float,
    val showUser: Boolean,
)

internal sealed interface ChatBodyRun {
    val width: Float

    data class Text(val text: String, override val width: Float) : ChatBodyRun

    data class Emote(
        val token: String,
        val url: String,
        val fallbackText: String,
        override val width: Float,
        val height: Float,
    ) : ChatBodyRun
}

internal data class ChatBodyLine(
    val runs: List<ChatBodyRun>,
    val width: Float,
    val height: Float,
)

internal data class ChatGiftDisplay(
    val accentArgb: Int,
    val bgArgb: Int,
    val userLine: String,
    val bodyLine: String,
)

/**
 * 右侧悬浮聊天流弹幕核心纯逻辑（零 UI / Skia 硬绑定，多端 1:1 共用）。
 */
object DanmakuChatLayout {

    const val MAX_VISIBLE_ITEMS = 36
    const val MAX_BODY_LINES = 3
    const val ENTER_ANIM_MILLIS = 220L
    const val TOP_FADE_RATIO = 0.22f
    const val BASE_WINDOW_MILLIS = 24_000L

    private val COLLAPSED_SUFFIX_REGEX = Regex("""\s+\(x\d+\)$""")
    private val ANONYMOUS_MASK_REGEX = Regex("""^[*·•?？\s]+$""")

    /** 深底白色描边风格下高对比柔和昵称亮色调色板（ARGB）。 */
    private val USER_COLOR_PALETTE = intArrayOf(
        0xFF7FE87A.toInt(),
        0xFFFF8FA3.toInt(),
        0xFFFFD166.toInt(),
        0xFF6BD4FF.toInt(),
        0xFFC5A3FF.toInt(),
        0xFFFFB36B.toInt(),
        0xFF6FFFE9.toInt(),
        0xFFF7A1C4.toInt(),
    )

    fun metricsFor(
        videoLeft: Float,
        videoTop: Float,
        videoWidth: Float,
        videoHeight: Float,
        style: DanmakuStyleConfig,
    ): DanmakuChatMetrics {
        val clean = style.sanitized()
        val safeW = videoWidth.coerceAtLeast(1f)
        val safeH = videoHeight.coerceAtLeast(1f)

        val maxColW = (safeW * 0.60f).coerceAtLeast(1f)
        val minColW = minOf(110f, safeW * DanmakuStyleConfig.MIN_CHAT_WIDTH_RATIO).coerceAtMost(maxColW)
        val columnWidth = (safeW * clean.chatWidthRatio).coerceIn(minColW, maxColW)
        val rightMargin = (safeW * 0.022f).coerceIn(minOf(6f, safeW * 0.08f), minOf(36f, safeW * 0.12f))
        val topMargin = (safeH * 0.04f).coerceIn(minOf(8f, safeH * 0.10f), minOf(36f, safeH * 0.15f))
        val bottomMargin = (safeH * 0.04f).coerceIn(minOf(8f, safeH * 0.10f), minOf(44f, safeH * 0.15f))

        val availH = (safeH - topMargin - bottomMargin).coerceAtLeast(safeH * 0.30f)
        val minPanelH = (availH * DanmakuStyleConfig.MIN_AREA_RATIO).coerceAtMost(availH)
        val panelHeight = (availH * clean.areaRatio).coerceIn(minPanelH, availH)

        val panelLeft: Float
        val panelRight: Float
        val panelTop: Float
        val panelBottom: Float
        val safePadX = minOf(4f, safeW * 0.01f)
        val safePadY = minOf(4f, safeH * 0.01f)
        if (clean.chatPosX == null && clean.chatPosY == null) {
            panelRight = videoLeft + safeW - rightMargin
            panelLeft = (panelRight - columnWidth).coerceAtLeast(videoLeft + safePadX).coerceAtMost(panelRight)
            panelBottom = videoTop + safeH - bottomMargin
            panelTop = (panelBottom - panelHeight).coerceAtLeast(videoTop + topMargin).coerceAtMost(panelBottom)
        } else {
            val minLeft = videoLeft + safePadX
            val maxLeft = (videoLeft + safeW - safePadX - columnWidth).coerceAtLeast(minLeft)
            val minTop = videoTop + safePadY
            val maxTop = (videoTop + safeH - safePadY - panelHeight).coerceAtLeast(minTop)
            val rawLeft = clean.chatPosX?.let { videoLeft + it * safeW }
                ?: (videoLeft + safeW - rightMargin - columnWidth)
            val rawTop = clean.chatPosY?.let { videoTop + it * safeH }
                ?: (videoTop + safeH - bottomMargin - panelHeight)
            panelLeft = rawLeft.coerceIn(minLeft, maxLeft)
            panelRight = (panelLeft + columnWidth).coerceAtMost(videoLeft + safeW - safePadX)
            panelTop = rawTop.coerceIn(minTop, maxTop)
            panelBottom = (panelTop + panelHeight).coerceAtMost(videoTop + safeH - safePadY)
        }
        val actualWidth = (panelRight - panelLeft).coerceAtLeast(1f)
        val actualHeight = (panelBottom - panelTop).coerceAtLeast(1f)

        val messageFontSizePx = (DanmakuLayout.fontSizeFor(safeH, clean.fontScale) * 0.78f).coerceIn(10f, 52f)
        val userFontSizePx = (messageFontSizePx * 0.78f).coerceIn(8.5f, 40f)
        val outlineWidthPx = (messageFontSizePx * 0.11f).coerceIn(1.1f, 4.5f)
        val itemGapPx = (messageFontSizePx * 0.52f).coerceAtLeast(4f)
        val lineGapPx = (messageFontSizePx * 0.12f).coerceAtLeast(1f)
        val fadeHeightPx = if (clean.chatFadeTop) (actualHeight * TOP_FADE_RATIO).coerceAtLeast(0f) else 0f
        val windowMillis = windowMillisFor(clean.speedFactor)

        return DanmakuChatMetrics(
            panelLeft = panelLeft,
            panelTop = panelTop,
            panelRight = panelRight,
            panelBottom = panelBottom,
            columnWidth = actualWidth,
            panelHeight = actualHeight,
            messageFontSizePx = messageFontSizePx,
            userFontSizePx = userFontSizePx,
            outlineWidthPx = outlineWidthPx,
            itemGapPx = itemGapPx,
            lineGapPx = lineGapPx,
            fadeHeightPx = fadeHeightPx,
            windowMillis = windowMillis,
            enterAnimMillis = ENTER_ANIM_MILLIS,
            fillAlpha = clean.opacity,
            outlineAlpha = clean.opacity * DanmakuLayout.OUTLINE_ALPHA_FACTOR,
            showUser = clean.chatShowUser,
        )
    }

    /** 是否为聊天流内展示的礼物或大航海事件。 */
    fun isGiftOrMemberEvent(item: DanmakuItem, sessionPlatform: PlatformId? = null): Boolean =
        item.isGiftBannerEvent(sessionPlatform) ||
            item.kind == DanmakuKind.GIFT ||
            item.kind == DanmakuKind.MEMBER

    /**
     * 筛选可进入右侧聊天流的弹幕条目：
     * - 醒目留言（SUPER_CHAT）由左下角独立卡片栈承载，不混入聊天流；
     * - 普通聊天（CHAT / OTHER）受 [includeNormal] 控制；
     * - 礼物与大航海按 [includeGifts] 内联融入聊天流，避免与右下独立横幅重影。
     */
    fun isChatStreamItem(
        item: DanmakuItem,
        includeNormal: Boolean,
        includeGifts: Boolean,
        sessionPlatform: PlatformId? = null,
    ): Boolean {
        if (item.kind == DanmakuKind.SUPER_CHAT) return false
        if (item.text.isBlank() && item.gift == null) return false
        if (isGiftOrMemberEvent(item, sessionPlatform)) {
            return includeGifts || (includeNormal && !item.isGiftBannerEvent(sessionPlatform))
        }
        return includeNormal
    }

    fun prepareChatStreamItems(
        items: List<DanmakuItem>,
        includeNormal: Boolean,
        includeGifts: Boolean,
        sessionPlatform: PlatformId? = null,
    ): List<DanmakuItem> {
        if (items.isEmpty() || (!includeNormal && !includeGifts)) return emptyList()
        val filtered = items.filter { isChatStreamItem(it, includeNormal, includeGifts, sessionPlatform) }
        if (filtered.size <= 1) return filtered
        for (i in 1 until filtered.size) {
            if (filtered[i].atMillis < filtered[i - 1].atMillis) {
                return filtered.sortedBy { it.atMillis }
            }
        }
        return filtered
    }

    /**
     * 二分查找当前时间窗口 `(nowMillis - windowMillis, nowMillis]` 内最新的至多 [maxItems] 条弹幕，
     * 返回升序列表（下标越大越新，排在聊天流越底部）。
     */
    fun visibleChatWindow(
        sortedItems: List<DanmakuItem>,
        nowMillis: Long,
        windowMillis: Long,
        maxItems: Int = MAX_VISIBLE_ITEMS,
    ): List<DanmakuItem> {
        if (sortedItems.isEmpty() || maxItems <= 0 || windowMillis <= 0L) return emptyList()
        val endIdx = upperBound(sortedItems, nowMillis)
        if (endIdx <= 0) return emptyList()
        val startTime = nowMillis - windowMillis
        val minStartIdx = lowerBound(sortedItems, startTime + 1L, hi = endIdx)
        val clippedStart = maxOf(minStartIdx, endIdx - maxItems)
        if (clippedStart >= endIdx) return emptyList()
        return sortedItems.subList(clippedStart, endIdx)
    }

    /**
     * 过滤不可靠/混淆昵称，避免误标单人发言人：
     * - 折叠去重弹幕（如 `666 (x15)`）汇总多人发言，隐藏单人昵称；
     * - 空白串、B 站匿名连接打码（`*`）均返回 `null`。
     */
    fun resolveChatUserDisplay(item: DanmakuItem): String? {
        if (COLLAPSED_SUFFIX_REGEX.containsMatchIn(item.text)) return null
        val trimmed = item.user.trim()
        if (trimmed.isEmpty()) return null
        if (ANONYMOUS_MASK_REGEX.matches(trimmed)) return null
        return trimmed
    }

    /** 为发送者计算确定性亮色（同一 uid / 用户名颜色稳定不闪烁）。 */
    fun userColorArgbFor(item: DanmakuItem): Int {
        val seed = if (item.uid > 0L) {
            (item.uid xor (item.uid ushr 32)).toInt()
        } else {
            item.user.trim().hashCode()
        }
        val idx = (seed and 0x7FFFFFFF) % USER_COLOR_PALETTE.size
        return USER_COLOR_PALETTE[idx]
    }

    /** 将礼物/大航海条目格式化为聊天流高亮条所需配色与简洁双行文案。 */
    internal fun resolveGiftDisplay(item: DanmakuItem): ChatGiftDisplay {
        val meta = item.gift
        val guardLevel = meta?.guardLevel?.takeIf { it in 1..3 }
            ?: if (item.kind == DanmakuKind.MEMBER) item.medalLevel.coerceIn(0, 3) else 0
        val isSilver = meta?.coinType.equals("silver", ignoreCase = true)
        val priceYuan = if (isSilver) 0.0 else item.effectivePriceYuan()
        val tierColors = GiftBannerLogic.tierColorsFor(priceYuan, guardLevel, isSilver)

        val userPart = resolveChatUserDisplay(item) ?: "观众"
        val guardText = GiftBannerLogic.guardLabel(guardLevel)
        val userLine = buildString {
            append(if (guardText != null) "⚓ " else "🎁 ")
            append(userPart)
            if (guardText != null) append(" · ").append(guardText)
        }

        val rawName = meta?.giftName?.trim()?.takeIf { it.isNotEmpty() }
        val count = meta?.count?.takeIf { it > 1 }
        val yuanText = GiftBannerLogic.formatYuan(priceYuan, isSilver, guardLevel)
        val actionText = when {
            rawName != null -> buildString {
                append("送出 ").append(rawName)
                if (count != null) append(" ×").append(count)
            }
            guardText != null && item.text.isBlank() -> "开通了 $guardText"
            else -> item.text.trim().ifBlank { "送出礼物" }
        }
        val bodyLine = if (yuanText.isNotEmpty() && !isSilver) "$actionText ($yuanText)" else actionText

        return ChatGiftDisplay(
            accentArgb = tierColors.accentBgArgb,
            bgArgb = tierColors.containerBgArgb,
            userLine = userLine,
            bodyLine = bodyLine,
        )
    }

    /** 计算底部最新消息到达时平滑上推的位移像素（到达 `enterAnimMillis` 后收敛到 0）。 */
    fun computeEnterPushPx(
        newestItemAtMillis: Long?,
        nowMillis: Long,
        enterAnimMillis: Long,
        newestSlotHeightPx: Float,
    ): Float {
        if (newestItemAtMillis == null || enterAnimMillis <= 0L || newestSlotHeightPx <= 0f) return 0f
        val age = nowMillis - newestItemAtMillis
        if (age < 0L || age >= enterAnimMillis) return 0f
        val progress = (age.toFloat() / enterAnimMillis.toFloat()).coerceIn(0f, 1f)
        val eased = 1f - (1f - progress) * (1f - progress) * (1f - progress)
        return ((1f - eased) * newestSlotHeightPx).coerceAtLeast(0f)
    }

    /** 计算条目在顶部渐隐区内的透明系数 `[0f, 1f]`。 */
    fun fadeAlphaForY(
        itemTopY: Float,
        itemBottomY: Float,
        panelTop: Float,
        fadeHeight: Float,
    ): Float {
        if (itemBottomY <= panelTop) return 0f
        if (fadeHeight <= 1f) return 1f
        val fadeEnd = panelTop + fadeHeight
        val centerY = (itemTopY + itemBottomY) * 0.5f
        if (centerY >= fadeEnd) return 1f
        return ((centerY - panelTop) / fadeHeight).coerceIn(0f, 1f)
    }

    /**
     * 将含表情的聊天流正文按最大列宽切分为至多 [maxLines] 行图文混排行；
     * 纯文本快速路径推荐优先交由各端原生多行排版器处理。
     */
    internal fun layoutChatBodyRuns(
        text: String,
        emotes: Map<String, EmoteSpec>,
        maxWidthPx: Float,
        fontSizePx: Float,
        lineHeightPx: Float,
        emoteImagesAvailable: (String) -> Pair<Float, Float>?,
        measureTextWidth: (String) -> Float,
        maxLines: Int = MAX_BODY_LINES,
    ): List<ChatBodyLine> {
        val safeWidth = maxWidthPx.coerceAtLeast(fontSizePx)
        val split = splitSegments(
            text = text,
            emotes = emotes,
            emoteSize = { spec, isStandalone ->
                val raw = emoteImagesAvailable(spec.url) ?: return@splitSegments null
                val aspect = if (raw.second > 0f) (raw.first / raw.second).coerceIn(0.4f, 4f) else 1f
                val computed = DanmakuTrack.computeEmoteSize(
                    aspect = aspect,
                    textSizePx = fontSizePx,
                    isStandalone = isStandalone,
                    viewWidthPx = safeWidth,
                    laneCount = MAX_BODY_LINES,
                    laneHeightPx = lineHeightPx,
                ) ?: return@splitSegments null
                val targetW = computed.width.coerceAtMost(safeWidth * 0.52f)
                val finalH = (targetW / aspect).coerceAtLeast(fontSizePx * 0.9f)
                EmoteSize(targetW, finalH)
            },
            measure = measureTextWidth,
        )

        val lines = ArrayList<ChatBodyLine>(maxLines)
        var currentRuns = ArrayList<ChatBodyRun>(4)
        var curW = 0f
        var curH = lineHeightPx

        fun flushLine() {
            if (currentRuns.isEmpty()) return
            lines += ChatBodyLine(currentRuns, curW, curH)
            currentRuns = ArrayList(4)
            curW = 0f
            curH = lineHeightPx
        }

        fun appendTextChunk(raw: String) {
            if (raw.isEmpty()) return
            var idx = 0
            while (idx < raw.length && lines.size < maxLines) {
                val remain = (safeWidth - curW).coerceAtLeast(0f)
                val full = raw.substring(idx)
                val fullW = measureTextWidth(full)
                if (fullW <= remain + 0.5f) {
                    currentRuns += ChatBodyRun.Text(full, fullW)
                    curW += fullW
                    break
                }
                if (curW > 0f && lines.size + 1 < maxLines && fullW <= safeWidth + 0.5f) {
                    flushLine()
                    continue
                }
                var end = idx
                var fitW = 0f
                while (end < raw.length) {
                    val charLen = Character.charCount(raw.codePointAt(end))
                    val candidate = raw.substring(idx, end + charLen)
                    val w = measureTextWidth(candidate)
                    if (w > remain && end > idx) break
                    if (w > remain && curW == 0f && end == idx) {
                        end += charLen
                        fitW = w
                        break
                    }
                    fitW = w
                    end += charLen
                }
                if (end <= idx) {
                    flushLine()
                    continue
                }
                val slice = raw.substring(idx, end)
                val isLastAllowedLine = lines.size == maxLines - 1 && end < raw.length
                if (isLastAllowedLine) {
                    val ell = "$slice…"
                    currentRuns += ChatBodyRun.Text(ell, measureTextWidth(ell))
                    curW += measureTextWidth(ell)
                    flushLine()
                    return
                }
                currentRuns += ChatBodyRun.Text(slice, fitW)
                curW += fitW
                idx = end
                if (idx < raw.length) {
                    flushLine()
                }
            }
        }

        for (seg in split.segments) {
            if (lines.size >= maxLines) break
            when (seg) {
                is Segment.Text -> appendTextChunk(seg.text)
                is Segment.Emote -> {
                    val eW = seg.width.coerceAtMost(safeWidth)
                    if (curW > 0f && curW + eW > safeWidth) {
                        if (lines.size >= maxLines - 1) break
                        flushLine()
                    }
                    currentRuns += ChatBodyRun.Emote(seg.token, seg.url, seg.fallbackText, eW, seg.height)
                    curW += eW
                    curH = maxOf(curH, seg.height)
                }
            }
        }
        flushLine()
        return lines
    }

    /**
     * 基于拖动起点的聊天流几何计算平移后的配置，带画幅内安全钳位与边缘/居中轻磁吸。
     */
    fun applyDragMove(
        startMetrics: DanmakuChatMetrics,
        totalDxPx: Float,
        totalDyPx: Float,
        videoLeft: Float,
        videoTop: Float,
        videoWidth: Float,
        videoHeight: Float,
        style: DanmakuStyleConfig,
        snapPx: Float = 8f,
    ): DanmakuStyleConfig {
        val clean = style.sanitized()
        val safeW = videoWidth.coerceAtLeast(1f)
        val safeH = videoHeight.coerceAtLeast(1f)
        val rightMargin = (safeW * 0.022f).coerceIn(minOf(6f, safeW * 0.08f), minOf(36f, safeW * 0.12f))
        val topMargin = (safeH * 0.04f).coerceIn(minOf(8f, safeH * 0.10f), minOf(36f, safeH * 0.15f))
        val bottomMargin = (safeH * 0.04f).coerceIn(minOf(8f, safeH * 0.10f), minOf(44f, safeH * 0.15f))
        val safePadX = minOf(4f, safeW * 0.01f)
        val safePadY = minOf(4f, safeH * 0.01f)

        val colW = startMetrics.columnWidth.coerceIn(1f, safeW)
        val panelH = startMetrics.panelHeight.coerceIn(1f, safeH)
        val minLeft = videoLeft + safePadX
        val maxLeft = (videoLeft + safeW - safePadX - colW).coerceAtLeast(minLeft)
        val minTop = videoTop + safePadY
        val maxTop = (videoTop + safeH - safePadY - panelH).coerceAtLeast(minTop)

        val dx = totalDxPx.takeIf { it.isFinite() } ?: 0f
        val dy = totalDyPx.takeIf { it.isFinite() } ?: 0f
        var nextLeft = (startMetrics.panelLeft + dx).coerceIn(minLeft, maxLeft)
        var nextTop = (startMetrics.panelTop + dy).coerceIn(minTop, maxTop)

        if (snapPx > 0f) {
            val snapTargetsX = floatArrayOf(
                (videoLeft + safeW - rightMargin - colW).coerceIn(minLeft, maxLeft),
                (videoLeft + rightMargin).coerceIn(minLeft, maxLeft),
                (videoLeft + (safeW - colW) * 0.5f).coerceIn(minLeft, maxLeft),
            )
            snapTargetsX.minByOrNull { abs(it - nextLeft) }?.let { nearest ->
                if (abs(nearest - nextLeft) <= snapPx) nextLeft = nearest
            }
            val snapTargetsY = floatArrayOf(
                (videoTop + safeH - bottomMargin - panelH).coerceIn(minTop, maxTop),
                (videoTop + topMargin).coerceIn(minTop, maxTop),
                (videoTop + (safeH - panelH) * 0.5f).coerceIn(minTop, maxTop),
            )
            snapTargetsY.minByOrNull { abs(it - nextTop) }?.let { nearest ->
                if (abs(nearest - nextTop) <= snapPx) nextTop = nearest
            }
        }

        val normX = round(((nextLeft - videoLeft) / safeW).coerceIn(0f, 1f) * 10_000f) / 10_000f
        val normY = round(((nextTop - videoTop) / safeH).coerceIn(0f, 1f) * 10_000f) / 10_000f
        return clean.copy(chatPosX = normX, chatPosY = normY).sanitized()
    }

    /**
     * 基于拖动起点与拖拽手柄方向计算缩放后的宽高占比与左上坐标，严格锚定对侧边缘不漂移。
     */
    fun applyResizeHandle(
        handle: ChatResizeHandle,
        startMetrics: DanmakuChatMetrics,
        totalDxPx: Float,
        totalDyPx: Float,
        videoLeft: Float,
        videoTop: Float,
        videoWidth: Float,
        videoHeight: Float,
        style: DanmakuStyleConfig,
    ): DanmakuStyleConfig {
        val clean = style.sanitized()
        val safeW = videoWidth.coerceAtLeast(1f)
        val safeH = videoHeight.coerceAtLeast(1f)
        val topMargin = (safeH * 0.04f).coerceIn(minOf(8f, safeH * 0.10f), minOf(36f, safeH * 0.15f))
        val bottomMargin = (safeH * 0.04f).coerceIn(minOf(8f, safeH * 0.10f), minOf(44f, safeH * 0.15f))
        val availH = (safeH - topMargin - bottomMargin).coerceAtLeast(safeH * 0.30f)

        val safePadX = minOf(4f, safeW * 0.01f)
        val safePadY = minOf(4f, safeH * 0.01f)
        val minLeft = videoLeft + safePadX
        val maxRight = videoLeft + safeW - safePadX
        val minTop = videoTop + safePadY
        val maxBottom = videoTop + safeH - safePadY

        val minW = (safeW * DanmakuStyleConfig.MIN_CHAT_WIDTH_RATIO).coerceAtLeast(1f)
        val maxW = (safeW * DanmakuStyleConfig.MAX_CHAT_WIDTH_RATIO).coerceAtLeast(minW).coerceAtMost(maxRight - minLeft)
        val minH = (availH * DanmakuStyleConfig.MIN_AREA_RATIO).coerceAtLeast(1f)
        val maxH = availH.coerceAtLeast(minH).coerceAtMost(maxBottom - minTop)

        val dx = totalDxPx.takeIf { it.isFinite() } ?: 0f
        val dy = totalDyPx.takeIf { it.isFinite() } ?: 0f

        var left = startMetrics.panelLeft.coerceIn(minLeft, maxRight)
        var right = startMetrics.panelRight.coerceIn(left, maxRight)
        var top = startMetrics.panelTop.coerceIn(minTop, maxBottom)
        var bottom = startMetrics.panelBottom.coerceIn(top, maxBottom)

        val movesLeft = handle == ChatResizeHandle.TOP_LEFT || handle == ChatResizeHandle.LEFT || handle == ChatResizeHandle.BOTTOM_LEFT
        val movesRight = handle == ChatResizeHandle.TOP_RIGHT || handle == ChatResizeHandle.RIGHT || handle == ChatResizeHandle.BOTTOM_RIGHT
        val movesTop = handle == ChatResizeHandle.TOP_LEFT || handle == ChatResizeHandle.TOP || handle == ChatResizeHandle.TOP_RIGHT
        val movesBottom = handle == ChatResizeHandle.BOTTOM_LEFT || handle == ChatResizeHandle.BOTTOM || handle == ChatResizeHandle.BOTTOM_RIGHT

        if (movesLeft) {
            val lo = maxOf(minLeft, right - maxW)
            val hi = maxOf(lo, right - minW)
            left = (startMetrics.panelLeft + dx).coerceIn(lo, hi)
        }
        if (movesRight) {
            val lo = minOf(maxRight, left + minW)
            val hi = maxOf(lo, minOf(maxRight, left + maxW))
            right = (startMetrics.panelRight + dx).coerceIn(lo, hi)
        }
        if (movesTop) {
            val lo = maxOf(minTop, bottom - maxH)
            val hi = maxOf(lo, bottom - minH)
            top = (startMetrics.panelTop + dy).coerceIn(lo, hi)
        }
        if (movesBottom) {
            val lo = minOf(maxBottom, top + minH)
            val hi = maxOf(lo, minOf(maxBottom, top + maxH))
            bottom = (startMetrics.panelBottom + dy).coerceIn(lo, hi)
        }

        val newWidthRatio = round(((right - left) / safeW).coerceIn(
            DanmakuStyleConfig.MIN_CHAT_WIDTH_RATIO,
            DanmakuStyleConfig.MAX_CHAT_WIDTH_RATIO,
        ) * 1000f) / 1000f
        val newAreaRatio = round(((bottom - top) / availH).coerceIn(
            DanmakuStyleConfig.MIN_AREA_RATIO,
            DanmakuStyleConfig.MAX_AREA_RATIO,
        ) * 1000f) / 1000f
        // 按取整后的宽高反推被拖动侧坐标，确保对侧锚边在像素级零抖动。
        val snappedLeft = if (movesLeft && !movesRight) {
            (right - newWidthRatio * safeW).coerceIn(minLeft, maxRight)
        } else {
            left
        }
        val snappedTop = if (movesTop && !movesBottom) {
            (bottom - newAreaRatio * availH).coerceIn(minTop, maxBottom)
        } else {
            top
        }
        val newPosX = round(((snappedLeft - videoLeft) / safeW).coerceIn(0f, 1f) * 10_000f) / 10_000f
        val newPosY = round(((snappedTop - videoTop) / safeH).coerceIn(0f, 1f) * 10_000f) / 10_000f

        return clean.copy(
            chatWidthRatio = newWidthRatio,
            areaRatio = newAreaRatio,
            chatPosX = newPosX,
            chatPosY = newPosY,
        ).sanitized()
    }

    /** 根据速率系数计算聊天流停留时间窗（毫秒，与 [metricsFor] 对齐）。 */
    fun windowMillisFor(speedFactor: Float): Long {
        val safeSpeed = speedFactor.takeIf { it.isFinite() && it > 0f }
            ?.coerceIn(DanmakuStyleConfig.MIN_SPEED_FACTOR, DanmakuStyleConfig.MAX_SPEED_FACTOR)
            ?: DanmakuStyleConfig.DEFAULT_SPEED_FACTOR
        return (BASE_WINDOW_MILLIS / safeSpeed.toDouble()).roundToLong().coerceIn(8_000L, 45_000L)
    }

    /** 检查样式是否开启右侧聊天流模式。 */
    fun isChatStreamMode(style: DanmakuStyleConfig): Boolean =
        style.sanitized().displayMode == DanmakuDisplayMode.CHAT_STREAM

    private fun lowerBound(items: List<DanmakuItem>, targetMs: Long, hi: Int = items.size): Int {
        var lo = 0
        var high = hi
        while (lo < high) {
            val mid = (lo + high) ushr 1
            if (items[mid].atMillis < targetMs) lo = mid + 1 else high = mid
        }
        return lo
    }

    private fun upperBound(items: List<DanmakuItem>, targetMs: Long): Int {
        var lo = 0
        var high = items.size
        while (lo < high) {
            val mid = (lo + high) ushr 1
            if (items[mid].atMillis <= targetMs) lo = mid + 1 else high = mid
        }
        return lo
    }
}
