package com.liverec.desktop.danmaku

import com.liverec.desktop.data.DanmakuChatEnterAnim
import com.liverec.desktop.data.DanmakuChatLayoutMode
import com.liverec.desktop.data.DanmakuChatStyle
import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.platform.PlatformId
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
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
    val medalFontSizePx: Float,
    val outlineWidthPx: Float,
    val itemGapPx: Float,
    val lineGapPx: Float,
    val fadeHeightPx: Float,
    val windowMillis: Long,
    val enterAnimMillis: Long,
    val enterAnimStyle: DanmakuChatEnterAnim = DanmakuChatEnterAnim.SLIDE_UP,
    val fillAlpha: Float,
    val outlineAlpha: Float,
    val showUser: Boolean,
    val chatStyle: DanmakuChatStyle = DanmakuChatStyle.BUBBLE,
    val chatLayout: DanmakuChatLayoutMode = DanmakuChatLayoutMode.STACKED,
    val bgOpacity: Float = DanmakuStyleConfig.DEFAULT_CHAT_BG_OPACITY,
    val cornerRadiusPx: Float = 10f,
    val panelPadPx: Float = 0f,
    val bubblePadXPx: Float = 9f,
    val bubblePadYPx: Float = 5.5f,
    val avatarSizePx: Float = 26f,
    val avatarGapPx: Float = 7f,
    val showAvatar: Boolean = true,
    val showMedal: Boolean = true,
    val showGifts: Boolean = true,
    val maxLines: Int = DanmakuStyleConfig.DEFAULT_CHAT_MAX_LINES,
    val maxItems: Int = DanmakuStyleConfig.DEFAULT_CHAT_MAX_ITEMS,
    val useStrongOutline: Boolean = false,
)

internal data class ChatAvatarSpec(
    val faceUrl: String?,
    val uid: Long = 0L,
    val glyph: String,
    val bgTopArgb: Int,
    val bgBottomArgb: Int,
    val ringArgb: Int,
)

internal data class ChatMedalDisplay(
    val name: String,
    val level: Int,
    val bgArgb: Int,
    val borderArgb: Int,
    val textArgb: Int,
) {
    val label: String get() = if (level > 0) "$name $level" else name
}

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

data class ChatEnterTransform(
    val alpha: Float = 1f,
    val offsetXPx: Float = 0f,
    val offsetYPx: Float = 0f,
    val scale: Float = 1f,
) {
    val isIdentity: Boolean
        get() = alpha >= 0.999f &&
            abs(offsetXPx) < 0.05f &&
            abs(offsetYPx) < 0.05f &&
            abs(scale - 1f) < 0.001f

    companion object {
        val IDENTITY = ChatEnterTransform()
    }
}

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

    /** 极简克制的统一银灰昵称色（ARGB），与纯白正文形成自然主次而不引入杂乱彩色。 */
    private const val UNIFIED_USER_COLOR_ARGB = 0xFFC4CCD8.toInt()

    /** 礼物与大航海卡片统一使用的唯一克制暖金点缀与深暖炭底色。 */
    private const val GIFT_ACCENT_GOLD_ARGB = 0xFFE2B765.toInt()
    private const val GIFT_CONTAINER_DARK_ARGB = 0xFF1B1812.toInt()

    /** 低饱和中性石墨/深灰默认首字头像底色（去除高饱和彩虹渐变）。 */
    private val AVATAR_NEUTRAL_PALETTE = intArrayOf(
        0xFF2D333E.toInt(),
        0xFF343A46.toInt(),
        0xFF2A313B.toInt(),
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
        val userFontSizePx = (messageFontSizePx * 0.80f).coerceIn(8.5f, 40f)
        val medalFontSizePx = (userFontSizePx * 0.78f).coerceIn(7.5f, 28f)
        val outlineWidthPx = (messageFontSizePx * 0.11f).coerceIn(1.1f, 4.5f)
        val baseGapFactor = when (clean.chatStyle) {
            DanmakuChatStyle.BUBBLE -> 0.38f
            DanmakuChatStyle.PANEL -> 0.32f
            DanmakuChatStyle.MINIMAL -> 0.44f
        }
        val itemGapPx = (messageFontSizePx * baseGapFactor * clean.chatLineSpacing).coerceAtLeast(3f)
        val lineGapPx = (messageFontSizePx * 0.14f).coerceAtLeast(1.5f)
        val fadeHeightPx = if (clean.chatFadeTop) (actualHeight * TOP_FADE_RATIO).coerceAtLeast(0f) else 0f
        val windowMillis = windowMillisFor(clean.speedFactor)
        val enterAnimStyle = clean.effectiveChatEnterAnim
        val enterAnimMillis = enterAnimMillisFor(enterAnimStyle)
        val scaleFactor = (messageFontSizePx / 18f).coerceIn(0.62f, 2.2f)
        val cornerRadiusPx = (clean.chatCornerRadius * scaleFactor).coerceIn(0f, 36f)
        val panelPadPx = if (clean.chatStyle == DanmakuChatStyle.PANEL) {
            (messageFontSizePx * 0.48f).coerceIn(6f, 20f)
        } else {
            0f
        }
        val bubblePadXPx = when (clean.chatStyle) {
            DanmakuChatStyle.BUBBLE -> (messageFontSizePx * 0.50f).coerceIn(6.5f, 18f)
            DanmakuChatStyle.PANEL -> (messageFontSizePx * 0.30f).coerceIn(4f, 12f)
            DanmakuChatStyle.MINIMAL -> 0f
        }
        val bubblePadYPx = when (clean.chatStyle) {
            DanmakuChatStyle.BUBBLE -> (messageFontSizePx * 0.30f).coerceIn(4f, 12f)
            DanmakuChatStyle.PANEL -> (messageFontSizePx * 0.20f).coerceIn(3f, 9f)
            DanmakuChatStyle.MINIMAL -> 0f
        }
        val avatarSizePx = when (clean.chatLayout) {
            DanmakuChatLayoutMode.STACKED -> (messageFontSizePx * 1.42f).coerceIn(16f, 48f)
            DanmakuChatLayoutMode.COMPACT -> (messageFontSizePx * 1.16f).coerceIn(14f, 40f)
        }
        val avatarGapPx = (messageFontSizePx * 0.38f).coerceIn(5f, 14f)
        val useStrongOutline = clean.chatStyle == DanmakuChatStyle.MINIMAL || clean.chatBgOpacity < 0.20f

        return DanmakuChatMetrics(
            panelLeft = panelLeft,
            panelTop = panelTop,
            panelRight = panelRight,
            panelBottom = panelBottom,
            columnWidth = actualWidth,
            panelHeight = actualHeight,
            messageFontSizePx = messageFontSizePx,
            userFontSizePx = userFontSizePx,
            medalFontSizePx = medalFontSizePx,
            outlineWidthPx = outlineWidthPx,
            itemGapPx = itemGapPx,
            lineGapPx = lineGapPx,
            fadeHeightPx = fadeHeightPx,
            windowMillis = windowMillis,
            enterAnimMillis = enterAnimMillis,
            enterAnimStyle = enterAnimStyle,
            fillAlpha = clean.opacity,
            outlineAlpha = clean.opacity * DanmakuLayout.OUTLINE_ALPHA_FACTOR,
            showUser = clean.chatShowUser,
            chatStyle = clean.chatStyle,
            chatLayout = clean.chatLayout,
            bgOpacity = clean.chatBgOpacity,
            cornerRadiusPx = cornerRadiusPx,
            panelPadPx = panelPadPx,
            bubblePadXPx = bubblePadXPx,
            bubblePadYPx = bubblePadYPx,
            avatarSizePx = avatarSizePx,
            avatarGapPx = avatarGapPx,
            showAvatar = clean.chatShowAvatar,
            showMedal = clean.chatShowMedal,
            showGifts = clean.chatShowGifts,
            maxLines = clean.chatMaxLines,
            maxItems = clean.chatMaxItems,
            useStrongOutline = useStrongOutline,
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
     * - [showChatGifts] 为 `false` 时隐藏全部平台的礼物与大航海卡片（含非 B 站礼物及免费银瓜子礼物）；
     * - [showChatGifts] 为 `true` 时，礼物与大航海按 [includeGifts] 内联融入聊天流，避免与右下独立横幅重影。
     */
    fun isChatStreamItem(
        item: DanmakuItem,
        includeNormal: Boolean,
        includeGifts: Boolean,
        sessionPlatform: PlatformId? = null,
        showChatGifts: Boolean = true,
    ): Boolean {
        if (item.kind == DanmakuKind.SUPER_CHAT) return false
        if (item.text.isBlank() && item.gift == null) return false
        if (isGiftOrMemberEvent(item, sessionPlatform)) {
            if (!showChatGifts) return false
            return includeGifts || (includeNormal && !item.isGiftBannerEvent(sessionPlatform))
        }
        return includeNormal
    }

    fun prepareChatStreamItems(
        items: List<DanmakuItem>,
        includeNormal: Boolean,
        includeGifts: Boolean,
        sessionPlatform: PlatformId? = null,
        showChatGifts: Boolean = true,
    ): List<DanmakuItem> {
        if (items.isEmpty() || (!includeNormal && !(includeGifts && showChatGifts))) return emptyList()
        val filtered = items.filter { isChatStreamItem(it, includeNormal, includeGifts, sessionPlatform, showChatGifts) }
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

    /** 返回克制统一的柔和银灰昵称色（保持纯白正文主导，避免多色杂乱）。 */
    fun userColorArgbFor(@Suppress("UNUSED_PARAMETER") item: DanmakuItem): Int = UNIFIED_USER_COLOR_ARGB

    private fun seedForUser(item: DanmakuItem): Int =
        if (item.uid > 0L) (item.uid xor (item.uid ushr 32)).toInt()
        else item.user.trim().hashCode()

    /**
     * 解析聊天流条目圆形头像参数（真实 URL 优先，缺失时生成低饱和中性石墨首字头像）。
     * 折叠去重汇总条（如 `666 (x15)`）及无有效身份的匿名条自动返回 `null`。
     */
    internal fun resolveChatAvatar(
        item: DanmakuItem,
        isGift: Boolean = false,
        giftAccentArgb: Int? = null,
    ): ChatAvatarSpec? {
        if (COLLAPSED_SUFFIX_REGEX.containsMatchIn(item.text)) return null
        val userName = resolveChatUserDisplay(item)
        val normalizedFace = item.userFaceUrl?.let(EmoteImages::normalizeChatAvatarUrl)
        if (userName == null && normalizedFace == null && !isGift) return null

        val glyph = extractAvatarGlyph(userName) ?: if (isGift) "礼" else "友"
        val tone = if (isGift) {
            0xFF332B1E.toInt()
        } else {
            AVATAR_NEUTRAL_PALETTE[(seedForUser(item) and 0x7FFFFFFF) % AVATAR_NEUTRAL_PALETTE.size]
        }
        val ring = when {
            isGift && giftAccentArgb != null -> (giftAccentArgb and 0x00FFFFFF) or 0x8C000000.toInt()
            else -> 0x2EFFFFFF
        }
        return ChatAvatarSpec(
            faceUrl = normalizedFace,
            uid = item.uid.coerceAtLeast(0L),
            glyph = glyph,
            bgTopArgb = tone,
            bgBottomArgb = tone,
            ringArgb = ring,
        )
    }

    private fun extractAvatarGlyph(userName: String?): String? {
        if (userName.isNullOrBlank()) return null
        var i = 0
        while (i < userName.length) {
            val cp = userName.codePointAt(i)
            if (Character.isLetterOrDigit(cp)) {
                val ch = String(Character.toChars(cp))
                return if (cp in 'a'.code..'z'.code) ch.uppercase() else ch
            }
            i += Character.charCount(cp)
        }
        val firstCp = userName.codePointAt(0)
        return String(Character.toChars(firstCp))
    }

    /** 解析粉丝勋章展示胶囊（统一中性半透明微胶囊，20 级以上微提暖白光泽，不堆砌杂色）。 */
    internal fun resolveMedalDisplay(item: DanmakuItem): ChatMedalDisplay? {
        if (COLLAPSED_SUFFIX_REGEX.containsMatchIn(item.text)) return null
        val raw = item.medalName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val shortName = if (raw.length > 6) raw.take(6) else raw
        val lv = item.medalLevel.coerceIn(0, 99)
        return if (lv >= 20) {
            ChatMedalDisplay(shortName, lv, 0x2BE2B765.toInt(), 0x4DE2B765.toInt(), 0xFFECD59E.toInt())
        } else {
            ChatMedalDisplay(shortName, lv, 0x24FFFFFF, 0x33FFFFFF, 0xFFDCE3EE.toInt())
        }
    }

    /** 根据出场动效类型返回对应的动画时长（毫秒）。 */
    fun enterAnimMillisFor(animStyle: DanmakuChatEnterAnim): Long = when (animStyle) {
        DanmakuChatEnterAnim.NONE -> 0L
        DanmakuChatEnterAnim.SLIDE_UP -> 240L
        DanmakuChatEnterAnim.SLIDE_RIGHT -> 260L
        DanmakuChatEnterAnim.FADE -> 260L
        DanmakuChatEnterAnim.POP -> 260L
        DanmakuChatEnterAnim.SPRING_UP -> 300L
    }

    /** 计算新消息进场时的淡入透明度 `[0f, 1f]`（保留给现有单测/外部调用）。 */
    fun computeEnterAlpha(
        itemAtMillis: Long,
        nowMillis: Long,
        enterAnimMillis: Long,
        animStyle: DanmakuChatEnterAnim = DanmakuChatEnterAnim.SLIDE_UP,
    ): Float = computeEnterTransform(
        itemAtMillis = itemAtMillis,
        nowMillis = nowMillis,
        enterAnimMillis = enterAnimMillis,
        animStyle = animStyle,
    ).alpha

    /** 计算单条新消息的出场变换（透明度、水平/垂直位移、缩放），供 Compose 与 Skia 逐帧 1:1 复现。 */
    fun computeEnterTransform(
        itemAtMillis: Long,
        nowMillis: Long,
        enterAnimMillis: Long,
        animStyle: DanmakuChatEnterAnim = DanmakuChatEnterAnim.SLIDE_UP,
        columnWidthPx: Float = 320f,
        itemHeightPx: Float = 40f,
    ): ChatEnterTransform {
        if (animStyle == DanmakuChatEnterAnim.NONE || enterAnimMillis <= 0L) return ChatEnterTransform.IDENTITY
        val age = nowMillis - itemAtMillis
        if (age < 0L || age >= enterAnimMillis) return ChatEnterTransform.IDENTITY
        val p = (age.toFloat() / enterAnimMillis.toFloat()).coerceIn(0f, 1f)
        val inv = 1f - p
        val quadOut = 1f - inv * inv
        val cubicOut = 1f - inv * inv * inv
        val c1 = 1.45f
        val c3 = c1 + 1f
        val backOut = 1f + c3 * (-inv) * (-inv) * (-inv) + c1 * (-inv) * (-inv)

        return when (animStyle) {
            DanmakuChatEnterAnim.NONE -> ChatEnterTransform.IDENTITY
            DanmakuChatEnterAnim.SLIDE_UP -> ChatEnterTransform(
                alpha = (0.14f + 0.86f * quadOut).coerceIn(0f, 1f),
                offsetYPx = (1f - cubicOut) * (itemHeightPx * 0.22f).coerceIn(4f, 14f),
            )
            DanmakuChatEnterAnim.SLIDE_RIGHT -> ChatEnterTransform(
                alpha = (0.10f + 0.90f * quadOut).coerceIn(0f, 1f),
                offsetXPx = (1f - cubicOut) * (columnWidthPx * 0.18f).coerceIn(18f, 60f),
            )
            DanmakuChatEnterAnim.FADE -> ChatEnterTransform(
                alpha = cubicOut.coerceIn(0f, 1f),
            )
            DanmakuChatEnterAnim.POP -> ChatEnterTransform(
                alpha = (0.12f + 0.88f * quadOut).coerceIn(0f, 1f),
                scale = (0.88f + 0.12f * backOut).coerceIn(0.86f, 1.04f),
            )
            DanmakuChatEnterAnim.SPRING_UP -> ChatEnterTransform(
                alpha = (0.10f + 0.90f * quadOut).coerceIn(0f, 1f),
                offsetYPx = (1f - backOut) * (itemHeightPx * 0.42f).coerceIn(10f, 26f),
                scale = (0.96f + 0.04f * cubicOut).coerceIn(0.95f, 1f),
            )
        }
    }

    /** 将礼物/大航海条目格式化为聊天流克制暖金高亮条所需配色与简洁双行文案（无花哨 Emoji）。 */
    internal fun resolveGiftDisplay(item: DanmakuItem): ChatGiftDisplay {
        val meta = item.gift
        val guardLevel = meta?.guardLevel?.takeIf { it in 1..3 }
            ?: if (item.kind == DanmakuKind.MEMBER) item.medalLevel.coerceIn(0, 3) else 0
        val isSilver = meta?.coinType.equals("silver", ignoreCase = true)
        val priceYuan = if (isSilver) 0.0 else item.effectivePriceYuan()

        val userPart = resolveChatUserDisplay(item) ?: "观众"
        val guardText = GiftBannerLogic.guardLabel(guardLevel)
        val userLine = if (guardText != null) "$userPart · $guardText" else userPart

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
            accentArgb = GIFT_ACCENT_GOLD_ARGB,
            bgArgb = GIFT_CONTAINER_DARK_ARGB,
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
        animStyle: DanmakuChatEnterAnim = DanmakuChatEnterAnim.SLIDE_UP,
    ): Float {
        if (
            newestItemAtMillis == null ||
            enterAnimMillis <= 0L ||
            newestSlotHeightPx <= 0f ||
            animStyle == DanmakuChatEnterAnim.NONE ||
            animStyle == DanmakuChatEnterAnim.FADE
        ) {
            return 0f
        }
        val age = nowMillis - newestItemAtMillis
        if (age < 0L || age >= enterAnimMillis) return 0f
        val p = (age.toFloat() / enterAnimMillis.toFloat()).coerceIn(0f, 1f)
        val inv = 1f - p
        return when (animStyle) {
            DanmakuChatEnterAnim.SPRING_UP -> {
                val spring = (1.0 - exp(-6.2 * p) * cos(8.5 * p)).toFloat()
                val endVal = (1.0 - exp(-6.2) * cos(8.5)).toFloat()
                val normalized = (spring / endVal).coerceIn(0f, 1.08f)
                (1f - normalized) * newestSlotHeightPx
            }
            else -> {
                val eased = 1f - inv * inv * inv
                ((1f - eased) * newestSlotHeightPx).coerceAtLeast(0f)
            }
        }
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
        firstLineOffsetPx: Float = 0f,
    ): List<ChatBodyLine> {
        val safeWidth = maxWidthPx.coerceAtLeast(fontSizePx)
        val firstLineMaxW = (safeWidth - firstLineOffsetPx.coerceAtLeast(0f)).coerceAtLeast(fontSizePx)
        val lineLimit = maxLines.coerceAtLeast(1)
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
                    laneCount = lineLimit,
                    laneHeightPx = lineHeightPx,
                ) ?: return@splitSegments null
                val targetW = computed.width.coerceAtMost(safeWidth * 0.52f)
                val finalH = (targetW / aspect).coerceAtLeast(fontSizePx * 0.9f)
                EmoteSize(targetW, finalH)
            },
            measure = measureTextWidth,
        )

        val lines = ArrayList<ChatBodyLine>(lineLimit)
        var currentRuns = ArrayList<ChatBodyRun>(4)
        var curW = 0f
        var curH = lineHeightPx

        fun activeLineWidth(): Float = if (lines.isEmpty()) firstLineMaxW else safeWidth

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
            while (idx < raw.length && lines.size < lineLimit) {
                val limitW = activeLineWidth()
                val remain = (limitW - curW).coerceAtLeast(0f)
                val full = raw.substring(idx)
                val fullW = measureTextWidth(full)
                if (fullW <= remain + 0.5f) {
                    currentRuns += ChatBodyRun.Text(full, fullW)
                    curW += fullW
                    break
                }
                if (curW > 0f && lines.size + 1 < lineLimit && fullW <= safeWidth + 0.5f) {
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
                val isLastAllowedLine = lines.size == lineLimit - 1 && end < raw.length
                if (isLastAllowedLine) {
                    val ell = "$slice…"
                    val ellW = measureTextWidth(ell)
                    currentRuns += ChatBodyRun.Text(ell, ellW)
                    curW += ellW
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
            if (lines.size >= lineLimit) break
            when (seg) {
                is Segment.Text -> appendTextChunk(seg.text)
                is Segment.Emote -> {
                    val limitW = activeLineWidth()
                    val eW = seg.width.coerceAtMost(safeWidth)
                    if (curW > 0f && curW + eW > limitW) {
                        if (lines.size >= lineLimit - 1) break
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
