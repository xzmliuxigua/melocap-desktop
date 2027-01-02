package com.liverec.desktop.editing

import org.jetbrains.skia.Canvas as SkiaCanvas
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterBlurMode
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontSlant
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.FontWeight
import org.jetbrains.skia.FontWidth
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.MaskFilter
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import org.jetbrains.skia.PaintStrokeJoin
import org.jetbrains.skia.RRect
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Shader
import org.jetbrains.skia.Surface
import org.jetbrains.skia.paragraph.Alignment
import org.jetbrains.skia.paragraph.FontCollection
import org.jetbrains.skia.paragraph.Paragraph
import org.jetbrains.skia.paragraph.ParagraphBuilder
import org.jetbrains.skia.paragraph.ParagraphStyle
import org.jetbrains.skia.paragraph.RectHeightMode
import org.jetbrains.skia.paragraph.RectWidthMode
import org.jetbrains.skia.paragraph.TextStyle
import java.util.Locale
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

/** 花字与动效字幕样式预设（剪映风格 7 套内置模板）。 */
enum class FancyTextPreset(val id: String, val labelZh: String) {
    CLASSIC("classic", "经典"),
    NEON_CYAN("neon_cyan", "霓虹发光"),
    VARIETY_YELLOW("variety_yellow", "综艺黄黑"),
    CREAM_ROUND("cream_round", "奶油胶囊"),
    CINEMA_WHITE("cinema_white", "电影字幕"),
    DANMAKU_RED("danmaku_red", "高能红黄"),
    CYBER_PINK("cyber_pink", "赛博粉紫");

    companion object {
        fun fromId(id: String?): FancyTextPreset {
            val clean = id?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return CLASSIC
            return entries.firstOrNull {
                it.id.equals(clean, ignoreCase = true) || it.name.equals(clean, ignoreCase = true)
            } ?: CLASSIC
        }
    }
}

/** 字幕卡拉 OK 高亮动效模式。 */
enum class KaraokeMode(val key: String, val labelZh: String) {
    OFF("off", "关闭"),
    SWEEP("sweep", "平滑扫色"),
    WORD_POP("word_pop", "逐词高亮");

    companion object {
        fun fromKey(key: String?): KaraokeMode {
            val clean = key?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return OFF
            return entries.firstOrNull {
                it.key.equals(clean, ignoreCase = true) || it.name.equals(clean, ignoreCase = true)
            } ?: OFF
        }
    }
}

/** 花字渲染完整样式规格（支持预设驱动与逐项覆盖）。 */
data class FancyTextStyleSpec(
    val text: String,
    val fontSizePx: Float = 42f,
    val maxWidthPx: Int = 1080,
    val preset: FancyTextPreset = FancyTextPreset.CLASSIC,
    val primaryColorArgb: Int = 0xFFFFFFFF.toInt(),
    val gradientEndColorArgb: Int? = null,
    val strokeColorArgb: Int = 0xDD000000.toInt(),
    val strokeWidthPx: Float = 3.6f,
    val outerStrokeColorArgb: Int? = null,
    val outerStrokeWidthPx: Float = 0f,
    val glowColorArgb: Int? = null,
    val glowRadiusPx: Float = 0f,
    val shadowColorArgb: Int? = 0x99000000.toInt(),
    val shadowOffsetXPx: Float = 0f,
    val shadowOffsetYPx: Float = 2.5f,
    val shadowBlurPx: Float = 3.5f,
    val bgColorArgb: Int = 0xFF000000.toInt(),
    val bgAlpha: Float = 0f,
    val bgCornerRadiusPx: Float = 12f,
    val bgBorderColorArgb: Int? = null,
    val bgBorderWidthPx: Float = 0f,
    val highlightColorArgb: Int = 0xFFFFD600.toInt(),
    val fontWeight: Int = FontWeight.BOLD,
) {
    companion object {
        /** 根据 [preset]、字号、主色与底框透明度生成风格化的花字完整样式规格。 */
        fun forPreset(
            text: String,
            preset: FancyTextPreset,
            fontSizePx: Float,
            primaryColorArgb: Int = 0xFFFFFFFF.toInt(),
            bgAlpha: Float = 0f,
            maxWidthPx: Int = 1080,
            highlightColorArgb: Int = 0xFFFFD600.toInt(),
        ): FancyTextStyleSpec {
            val fs = if (fontSizePx.isFinite()) fontSizePx.coerceIn(12f, 240f) else 42f
            val safeMaxW = maxWidthPx.coerceAtLeast(32)
            val safeBgAlpha = if (bgAlpha.isFinite()) bgAlpha.coerceIn(0f, 1f) else 0f
            val isDefaultWhite = (primaryColorArgb and 0x00FFFFFF) == 0x00FFFFFF

            return when (preset) {
                FancyTextPreset.CLASSIC -> FancyTextStyleSpec(
                    text = text,
                    fontSizePx = fs,
                    maxWidthPx = safeMaxW,
                    preset = preset,
                    primaryColorArgb = primaryColorArgb,
                    gradientEndColorArgb = null,
                    strokeColorArgb = 0xE6000000.toInt(),
                    strokeWidthPx = (fs * 0.095f).coerceAtLeast(1.8f),
                    shadowColorArgb = 0x99000000.toInt(),
                    shadowOffsetXPx = 0f,
                    shadowOffsetYPx = fs * 0.055f,
                    shadowBlurPx = fs * 0.08f,
                    bgColorArgb = 0xFF0A0D12.toInt(),
                    bgAlpha = safeBgAlpha,
                    bgCornerRadiusPx = fs * 0.30f,
                    highlightColorArgb = highlightColorArgb,
                    fontWeight = FontWeight.BOLD,
                )

                FancyTextPreset.NEON_CYAN -> FancyTextStyleSpec(
                    text = text,
                    fontSizePx = fs,
                    maxWidthPx = safeMaxW,
                    preset = preset,
                    primaryColorArgb = if (isDefaultWhite) 0xFFE6FFFF.toInt() else primaryColorArgb,
                    gradientEndColorArgb = if (isDefaultWhite) 0xFF42F5FF.toInt() else blendArgb(primaryColorArgb, 0xFF00E5FF.toInt(), 0.55f),
                    strokeColorArgb = 0xFF0099B8.toInt(),
                    strokeWidthPx = (fs * 0.065f).coerceAtLeast(1.5f),
                    outerStrokeColorArgb = 0xCC00303D.toInt(),
                    outerStrokeWidthPx = (fs * 0.115f).coerceAtLeast(2.4f),
                    glowColorArgb = 0xFF00E5FF.toInt(),
                    glowRadiusPx = (fs * 0.28f).coerceAtLeast(5f),
                    shadowColorArgb = null,
                    bgColorArgb = 0xFF04141D.toInt(),
                    bgAlpha = safeBgAlpha,
                    bgCornerRadiusPx = fs * 0.36f,
                    bgBorderColorArgb = if (safeBgAlpha > 0.02f) 0xCC22EEFF.toInt() else null,
                    bgBorderWidthPx = (fs * 0.045f).coerceAtLeast(1.5f),
                    highlightColorArgb = highlightColorArgb,
                    fontWeight = FontWeight.EXTRA_BOLD,
                )

                FancyTextPreset.VARIETY_YELLOW -> FancyTextStyleSpec(
                    text = text,
                    fontSizePx = fs,
                    maxWidthPx = safeMaxW,
                    preset = preset,
                    primaryColorArgb = if (isDefaultWhite) 0xFFFFF14F.toInt() else primaryColorArgb,
                    gradientEndColorArgb = if (isDefaultWhite) 0xFFFF9500.toInt() else blendArgb(primaryColorArgb, 0xFFFF8800.toInt(), 0.45f),
                    strokeColorArgb = 0xFFFFFFFF.toInt(),
                    strokeWidthPx = (fs * 0.085f).coerceAtLeast(2.0f),
                    outerStrokeColorArgb = 0xFF14110E.toInt(),
                    outerStrokeWidthPx = (fs * 0.20f).coerceAtLeast(4.2f),
                    shadowColorArgb = 0xCC000000.toInt(),
                    shadowOffsetXPx = fs * 0.06f,
                    shadowOffsetYPx = fs * 0.09f,
                    shadowBlurPx = fs * 0.05f,
                    bgColorArgb = 0xFF121212.toInt(),
                    bgAlpha = safeBgAlpha,
                    bgCornerRadiusPx = fs * 0.34f,
                    highlightColorArgb = highlightColorArgb,
                    fontWeight = FontWeight.EXTRA_BOLD,
                )

                FancyTextPreset.CREAM_ROUND -> FancyTextStyleSpec(
                    text = text,
                    fontSizePx = fs,
                    maxWidthPx = safeMaxW,
                    preset = preset,
                    primaryColorArgb = if (isDefaultWhite) 0xFF4A2E1B.toInt() else primaryColorArgb,
                    gradientEndColorArgb = null,
                    strokeColorArgb = 0xB8FFFDF8.toInt(),
                    strokeWidthPx = (fs * 0.045f).coerceAtLeast(1.0f),
                    shadowColorArgb = 0x3363422B,
                    shadowOffsetXPx = 0f,
                    shadowOffsetYPx = fs * 0.04f,
                    shadowBlurPx = fs * 0.07f,
                    bgColorArgb = 0xFFFFF6E6.toInt(),
                    // 奶油胶囊自带高不透明柔暖底框
                    bgAlpha = max(safeBgAlpha, 0.92f),
                    bgCornerRadiusPx = fs * 0.95f,
                    bgBorderColorArgb = 0xFFE8C699.toInt(),
                    bgBorderWidthPx = (fs * 0.06f).coerceAtLeast(2.0f),
                    highlightColorArgb = highlightColorArgb,
                    fontWeight = FontWeight.BOLD,
                )

                FancyTextPreset.CINEMA_WHITE -> FancyTextStyleSpec(
                    text = text,
                    fontSizePx = fs,
                    maxWidthPx = safeMaxW,
                    preset = preset,
                    primaryColorArgb = if (isDefaultWhite) 0xFFF7F4EC.toInt() else primaryColorArgb,
                    gradientEndColorArgb = null,
                    strokeColorArgb = 0xB8000000.toInt(),
                    strokeWidthPx = (fs * 0.052f).coerceAtLeast(1.2f),
                    shadowColorArgb = 0xC8000000.toInt(),
                    shadowOffsetXPx = 0f,
                    shadowOffsetYPx = fs * 0.05f,
                    shadowBlurPx = (fs * 0.14f).coerceAtLeast(3.0f),
                    bgColorArgb = 0xFF060708.toInt(),
                    bgAlpha = safeBgAlpha,
                    bgCornerRadiusPx = fs * 0.18f,
                    highlightColorArgb = highlightColorArgb,
                    fontWeight = FontWeight.SEMI_BOLD,
                )

                FancyTextPreset.DANMAKU_RED -> FancyTextStyleSpec(
                    text = text,
                    fontSizePx = fs,
                    maxWidthPx = safeMaxW,
                    preset = preset,
                    primaryColorArgb = if (isDefaultWhite) 0xFFFF3B4E.toInt() else primaryColorArgb,
                    gradientEndColorArgb = if (isDefaultWhite) 0xFFFFA800.toInt() else blendArgb(primaryColorArgb, 0xFFFFB000.toInt(), 0.50f),
                    strokeColorArgb = 0xFFFFEC5C.toInt(),
                    strokeWidthPx = (fs * 0.088f).coerceAtLeast(2.0f),
                    outerStrokeColorArgb = 0xFF2B0008.toInt(),
                    outerStrokeWidthPx = (fs * 0.195f).coerceAtLeast(4.0f),
                    glowColorArgb = 0xCCFF3D2E.toInt(),
                    glowRadiusPx = (fs * 0.18f).coerceAtLeast(4f),
                    shadowColorArgb = 0xBB000000.toInt(),
                    shadowOffsetXPx = 0f,
                    shadowOffsetYPx = fs * 0.07f,
                    shadowBlurPx = fs * 0.08f,
                    bgColorArgb = 0xFF24040A.toInt(),
                    bgAlpha = safeBgAlpha,
                    bgCornerRadiusPx = fs * 0.34f,
                    highlightColorArgb = highlightColorArgb,
                    fontWeight = FontWeight.EXTRA_BOLD,
                )

                FancyTextPreset.CYBER_PINK -> FancyTextStyleSpec(
                    text = text,
                    fontSizePx = fs,
                    maxWidthPx = safeMaxW,
                    preset = preset,
                    primaryColorArgb = if (isDefaultWhite) 0xFFFF66E5.toInt() else primaryColorArgb,
                    gradientEndColorArgb = if (isDefaultWhite) 0xFF8C52FF.toInt() else blendArgb(primaryColorArgb, 0xFF8C52FF.toInt(), 0.55f),
                    strokeColorArgb = 0xFFFFFFFF.toInt(),
                    strokeWidthPx = (fs * 0.055f).coerceAtLeast(1.4f),
                    outerStrokeColorArgb = 0xFF2A0944.toInt(),
                    outerStrokeWidthPx = (fs * 0.135f).coerceAtLeast(3.0f),
                    glowColorArgb = 0xFFFF38D1.toInt(),
                    glowRadiusPx = (fs * 0.26f).coerceAtLeast(5f),
                    shadowColorArgb = 0x99300850.toInt(),
                    shadowOffsetXPx = fs * 0.04f,
                    shadowOffsetYPx = fs * 0.05f,
                    shadowBlurPx = fs * 0.08f,
                    bgColorArgb = 0xFF160524.toInt(),
                    bgAlpha = safeBgAlpha,
                    bgCornerRadiusPx = fs * 0.38f,
                    bgBorderColorArgb = if (safeBgAlpha > 0.02f) 0xCCFF52E0.toInt() else null,
                    bgBorderWidthPx = (fs * 0.045f).coerceAtLeast(1.5f),
                    highlightColorArgb = highlightColorArgb,
                    fontWeight = FontWeight.EXTRA_BOLD,
                )
            }
        }
    }
}

/** 单个卡拉 OK 加权词元的时间映射区间（UTF-16 索引与毫秒起止均闭开对齐）。 */
data class KaraokeTokenSpan(
    val text: String,
    val startIndex: Int,
    val endIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val weight: Float,
    val isWhitespace: Boolean = false,
    val isPunctuation: Boolean = false,
)

/**
 * 确定性加权分词与时间映射：
 * - 支持中英文混合：汉字/假名/韩文逐字切分（权重 `1.0`），连续英文单词/数字合并为整体词元并按长度比例赋权；
 * - 标点符号权重 `0.35`，空格/空白字符权重 `0.15`；
 * - Emoji 代理对、ZWJ 连字序列（如 `👨‍👩‍👧‍👦`）、肤色修饰符、旗帜区域指示符与变体选择符均按完整字素簇保留，绝不撕裂；
 * - 输出首尾严格贴合 `[startMs, endMs]` 且相邻词元无缝衔接（`spans[i].endMs == spans[i + 1].startMs`）。
 */
fun computeKaraokeCharTimings(text: String, startMs: Long, endMs: Long): List<KaraokeTokenSpan> {
    if (text.isEmpty()) return emptyList()
    val safeStart = startMs.coerceAtLeast(0L)
    val safeEnd = max(endMs, safeStart)
    val totalDuration = safeEnd - safeStart

    data class RawToken(
        val startIndex: Int,
        val endIndex: Int,
        val weight: Float,
        val isWhitespace: Boolean,
        val isPunctuation: Boolean,
    )

    val rawTokens = ArrayList<RawToken>(text.length)
    var i = 0
    val len = text.length
    while (i < len) {
        val cp = Character.codePointAt(text, i)
        val cpLen = Character.charCount(cp)

        when {
            Character.isWhitespace(cp) -> {
                rawTokens.add(
                    RawToken(
                        startIndex = i,
                        endIndex = i + cpLen,
                        weight = 0.15f,
                        isWhitespace = true,
                        isPunctuation = false,
                    ),
                )
                i += cpLen
            }

            isAsciiWordChar(cp) && !isKeycapStart(text, i, cp, cpLen) -> {
                val start = i
                var j = i + cpLen
                while (j < len) {
                    val nextCp = Character.codePointAt(text, j)
                    val nextLen = Character.charCount(nextCp)
                    if (isAsciiWordChar(nextCp)) {
                        j += nextLen
                    } else if ((nextCp == '\''.code || nextCp == '-'.code) && j + nextLen < len && isAsciiWordChar(Character.codePointAt(text, j + nextLen))) {
                        j += nextLen
                    } else {
                        break
                    }
                }
                val wordLen = j - start
                // 英文词元按音节近似线性加权（单字母 0.8，5 字母词约 2.1，长词自然延长）
                val wordWeight = if (wordLen <= 1) 0.80f else (0.85f + (wordLen - 1) * 0.32f)
                rawTokens.add(
                    RawToken(
                        startIndex = start,
                        endIndex = j,
                        weight = wordWeight,
                        isWhitespace = false,
                        isPunctuation = false,
                    ),
                )
                i = j
            }

            else -> {
                val end = advanceGraphemeCluster(text, i)
                val firstCp = cp
                val punct = (end - i == cpLen) && isPunctuationCodePoint(firstCp)
                val weight = if (punct) 0.35f else 1.0f
                rawTokens.add(
                    RawToken(
                        startIndex = i,
                        endIndex = end,
                        weight = weight,
                        isWhitespace = false,
                        isPunctuation = punct,
                    ),
                )
                i = end
            }
        }
    }

    if (rawTokens.isEmpty()) return emptyList()
    val totalWeight = rawTokens.sumOf { it.weight.toDouble() }.coerceAtLeast(1e-6)
    val result = ArrayList<KaraokeTokenSpan>(rawTokens.size)
    var accWeight = 0.0
    var cursorMs = safeStart

    for (idx in rawTokens.indices) {
        val tok = rawTokens[idx]
        accWeight += tok.weight.toDouble()
        val nextMs = if (idx == rawTokens.lastIndex) {
            safeEnd
        } else {
            val mapped = safeStart + (totalDuration.toDouble() * (accWeight / totalWeight)).roundToLong()
            mapped.coerceIn(cursorMs, safeEnd)
        }
        result.add(
            KaraokeTokenSpan(
                text = text.substring(tok.startIndex, tok.endIndex),
                startIndex = tok.startIndex,
                endIndex = tok.endIndex,
                startMs = cursorMs,
                endMs = nextMs,
                weight = tok.weight,
                isWhitespace = tok.isWhitespace,
                isPunctuation = tok.isPunctuation,
            ),
        )
        cursorMs = nextMs
    }
    return result
}

private fun isAsciiWordChar(cp: Int): Boolean =
    (cp in 'a'.code..'z'.code) ||
        (cp in 'A'.code..'Z'.code) ||
        (cp in '0'.code..'9'.code) ||
        cp == '_'.code

private fun isKeycapStart(text: String, idx: Int, cp: Int, cpLen: Int): Boolean {
    if (cp !in '0'.code..'9'.code && cp != '#'.code && cp != '*'.code) return false
    var next = idx + cpLen
    if (next < text.length && Character.codePointAt(text, next) == 0xFE0F) {
        next += 1
    }
    return next < text.length && Character.codePointAt(text, next) == 0x20E3
}

private fun isRegionalIndicator(cp: Int): Boolean = cp in 0x1F1E6..0x1F1FF
private fun isSkinToneModifier(cp: Int): Boolean = cp in 0x1F3FB..0x1F3FF
private fun isVariationSelector(cp: Int): Boolean = cp == 0xFE0E || cp == 0xFE0F || cp in 0xE0100..0xE01EF
private fun isCombiningMark(cp: Int): Boolean = when (Character.getType(cp)) {
    Character.NON_SPACING_MARK.toInt(),
    Character.ENCLOSING_MARK.toInt(),
    Character.COMBINING_SPACING_MARK.toInt(),
    -> true
    else -> false
}

private fun isPunctuationCodePoint(cp: Int): Boolean {
    if (cp in 0x3001..0x303F || cp in 0xFF01..0xFF0F || cp in 0xFF1A..0xFF20 || cp in 0xFF3B..0xFF40 || cp in 0xFF5B..0xFF65) {
        return true
    }
    return when (Character.getType(cp)) {
        Character.CONNECTOR_PUNCTUATION.toInt(),
        Character.DASH_PUNCTUATION.toInt(),
        Character.START_PUNCTUATION.toInt(),
        Character.END_PUNCTUATION.toInt(),
        Character.INITIAL_QUOTE_PUNCTUATION.toInt(),
        Character.FINAL_QUOTE_PUNCTUATION.toInt(),
        Character.OTHER_PUNCTUATION.toInt(),
        -> true
        else -> false
    }
}

/** 推进一个完整的 Unicode 字素簇，保证 Emoji 代理对、国旗、肤色修饰、键帽与 ZWJ 连字绝不被拆分。 */
private fun advanceGraphemeCluster(text: String, start: Int): Int {
    val len = text.length
    var idx = start
    val firstCp = Character.codePointAt(text, idx)
    idx += Character.charCount(firstCp)

    // 区域指示符（国旗 Emoji，如 🇨🇳）成对组合
    if (isRegionalIndicator(firstCp) && idx < len) {
        val secondCp = Character.codePointAt(text, idx)
        if (isRegionalIndicator(secondCp)) {
            idx += Character.charCount(secondCp)
            return idx
        }
    }

    while (idx < len) {
        val nextCp = Character.codePointAt(text, idx)
        val nextLen = Character.charCount(nextCp)
        when {
            isVariationSelector(nextCp) || isSkinToneModifier(nextCp) || isCombiningMark(nextCp) || nextCp == 0x20E3 -> {
                idx += nextLen
            }
            nextCp == 0x200D -> {
                // ZWJ 连字：消费 ZWJ 以及紧随其后的基础码点
                idx += nextLen
                if (idx < len) {
                    val joinedCp = Character.codePointAt(text, idx)
                    idx += Character.charCount(joinedCp)
                }
            }
            else -> break
        }
    }
    return idx
}

/** 离屏光栅化后的花字 PNG 与 Skia 图像句柄（调用方负责关闭 [skiaImage]）。 */
data class RenderedFancyText(
    val width: Int,
    val height: Int,
    val pngBytes: ByteArray,
    val skiaImage: SkiaImage,
) : AutoCloseable {
    override fun close() {
        if (!skiaImage.isClosed) {
            runCatching { skiaImage.close() }
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RenderedFancyText) return false
        return width == other.width &&
            height == other.height &&
            pngBytes.contentEquals(other.pngBytes) &&
            skiaImage == other.skiaImage
    }

    override fun hashCode(): Int {
        var result = width
        result = 31 * result + height
        result = 31 * result + pngBytes.contentHashCode()
        result = 31 * result + skiaImage.hashCode()
        return result
    }
}

/**
 * 基于 Skia `ParagraphBuilder` 与 `Surface.makeRasterN32Premul` 的花字与卡拉 OK 字幕渲染器。
 *
 * 实时预览画布与 FFmpeg 离屏导出共用同一套渲染代码与精灵双缓存，保证像素级 1:1 一致。
 */
object FancyTextSkiaRenderer {

    private const val MAX_KARAOKE_CACHE_ENTRIES = 24
    private const val KARAOKE_TIMELINE_UNIT_MS = 10_000L

    private val preferredFontFamilies = arrayOf(
        "Microsoft YaHei UI",
        "Microsoft YaHei",
        "DengXian",
        "SimHei",
        "PingFang SC",
        "Noto Sans CJK SC",
        "Segoe UI Emoji",
        "SansSerif",
    )

    private val renderLock = Any()

    private val fontCollection: FontCollection by lazy {
        FontCollection().apply {
            setDefaultFontManager(FontMgr.default)
        }
    }

    private data class KaraokeCacheKey(
        val cueText: String,
        val translationText: String?,
        val preset: FancyTextPreset,
        val fontSizeTenths: Int,
        val primaryColorArgb: Int,
        val highlightColorArgb: Int,
        val bgAlphaPct: Int,
        val maxWidthPx: Int,
    )

    private data class TokenGeometry(
        val span: KaraokeTokenSpan,
        val rects: List<Rect>,
    )

    private class CachedKaraokeSprite(
        val width: Int,
        val height: Int,
        val baseImage: SkiaImage,
        val highlightImage: SkiaImage,
        val tokenGeometries: List<TokenGeometry>,
        val primaryAreaRect: Rect,
    ) : AutoCloseable {
        override fun close() {
            runCatching { if (!baseImage.isClosed) baseImage.close() }
            runCatching { if (!highlightImage.isClosed) highlightImage.close() }
        }
    }

    private val karaokeCache = object : LinkedHashMap<KaraokeCacheKey, CachedKaraokeSprite>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<KaraokeCacheKey, CachedKaraokeSprite>): Boolean {
            if (size > MAX_KARAOKE_CACHE_ENTRIES) {
                eldest.value.close()
                return true
            }
            return false
        }
    }

    /** 释放卡拉 OK 精灵缓存持有的 Skia 原生位图。 */
    fun clearCaches() {
        synchronized(renderLock) {
            karaokeCache.values.forEach { it.close() }
            karaokeCache.clear()
        }
    }

    /** 将花字光栅化为透明背景 PNG 及 Skia [SkiaImage]。 */
    fun renderOverlayPng(
        text: String,
        preset: FancyTextPreset,
        fontSizePx: Float,
        primaryColorArgb: Int,
        bgAlpha: Float,
        maxWidthPx: Int,
    ): RenderedFancyText {
        val spec = FancyTextStyleSpec.forPreset(
            text = text,
            preset = preset,
            fontSizePx = fontSizePx,
            primaryColorArgb = primaryColorArgb,
            bgAlpha = bgAlpha,
            maxWidthPx = maxWidthPx,
        )
        return renderOverlayPng(spec)
    }

    /** 按完整 [FancyTextStyleSpec] 将花字光栅化为透明背景 PNG 及 Skia [SkiaImage]。 */
    fun renderOverlayPng(spec: FancyTextStyleSpec): RenderedFancyText = synchronized(renderLock) {
        if (spec.text.isBlank()) {
            return@synchronized renderEmptyImage()
        }
        val metrics = measureOverlayLayout(spec)
        val surfW = max(2, ceil(metrics.totalWidth).toInt())
        val surfH = max(2, ceil(metrics.totalHeight).toInt())
        val surface = Surface.makeRasterN32Premul(surfW, surfH)
        try {
            val canvas = surface.canvas
            canvas.clear(0)
            drawOverlayInternal(canvas, spec, metrics, surfW * 0.5f, surfH * 0.5f)
            val snapshot = surface.makeImageSnapshot()
            val pngBytes = try {
                snapshot.encodeToData(EncodedImageFormat.PNG, 100)?.use { it.bytes } ?: ByteArray(0)
            } catch (t: Throwable) {
                runCatching { snapshot.close() }
                throw t
            }
            RenderedFancyText(
                width = surfW,
                height = surfH,
                pngBytes = pngBytes,
                skiaImage = snapshot,
            )
        } finally {
            surface.close()
        }
    }

    /** 将花字以 `(centerX, centerY)` 为中心直接绘制到指定 Skia [SkiaCanvas]（预览与导出共享）。 */
    fun renderOverlayToCanvas(
        canvas: SkiaCanvas,
        text: String,
        preset: FancyTextPreset,
        fontSizePx: Float,
        primaryColorArgb: Int,
        bgAlpha: Float,
        maxWidthPx: Int,
        centerX: Float,
        centerY: Float,
    ) {
        if (text.isBlank()) return
        val spec = FancyTextStyleSpec.forPreset(
            text = text,
            preset = preset,
            fontSizePx = fontSizePx,
            primaryColorArgb = primaryColorArgb,
            bgAlpha = bgAlpha,
            maxWidthPx = maxWidthPx,
        )
        renderOverlayToCanvas(canvas, spec, centerX, centerY)
    }

    /** 按完整 [FancyTextStyleSpec] 将花字绘制到指定 Skia [SkiaCanvas]。 */
    fun renderOverlayToCanvas(
        canvas: SkiaCanvas,
        spec: FancyTextStyleSpec,
        centerX: Float,
        centerY: Float,
    ) {
        if (spec.text.isBlank()) return
        synchronized(renderLock) {
            val metrics = measureOverlayLayout(spec)
            drawOverlayInternal(canvas, spec, metrics, centerX, centerY)
        }
    }

    /**
     * 在 Skia [SkiaCanvas] 上渲染卡拉 OK 动效字幕（支持双语译文、双精灵扫色 [KaraokeMode.SWEEP] 与
     * 逐词弹跳高亮胶囊 [KaraokeMode.WORD_POP]）。
     */
    fun renderKaraokeSubtitleToCanvas(
        canvas: SkiaCanvas,
        cueText: String,
        translationText: String?,
        progress: Float,
        mode: KaraokeMode,
        preset: FancyTextPreset,
        fontSizePx: Float,
        primaryColorArgb: Int,
        highlightColorArgb: Int,
        bgAlpha: Float,
        canvasWidth: Int,
        canvasHeight: Int,
        yAnchorFraction: Float,
    ) {
        val cleanCue = cueText.trimEnd('\r')
        val cleanTrans = translationText?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanCue.isBlank() && cleanTrans == null) return
        if (canvasWidth <= 0 || canvasHeight <= 0) return

        val clampedProgress = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
        val safeFs = if (fontSizePx.isFinite()) fontSizePx.coerceIn(12f, 240f) else 42f
        val safeBgAlpha = if (bgAlpha.isFinite()) bgAlpha.coerceIn(0f, 1f) else 0f
        val maxWidthPx = (canvasWidth * 0.88f).roundToInt().coerceAtLeast(64)

        val key = KaraokeCacheKey(
            cueText = cleanCue,
            translationText = cleanTrans,
            preset = preset,
            fontSizeTenths = (safeFs * 10f).roundToInt(),
            primaryColorArgb = primaryColorArgb,
            highlightColorArgb = highlightColorArgb,
            bgAlphaPct = (safeBgAlpha * 100f).roundToInt(),
            maxWidthPx = maxWidthPx,
        )

        synchronized(renderLock) {
            val sprite = karaokeCache.getOrPut(key) {
                buildKaraokeSprite(
                    cueText = cleanCue,
                    translationText = cleanTrans,
                    preset = preset,
                    fontSizePx = safeFs,
                    primaryColorArgb = primaryColorArgb,
                    highlightColorArgb = highlightColorArgb,
                    bgAlpha = safeBgAlpha,
                    maxWidthPx = maxWidthPx,
                )
            }
            if (sprite.baseImage.isClosed || sprite.highlightImage.isClosed) return

            val centerX = canvasWidth * 0.5f
            val anchorY = canvasHeight * yAnchorFraction.coerceIn(0.05f, 0.95f)
            val drawLeft = centerX - sprite.width * 0.5f
            val drawTop = (anchorY - sprite.height * 0.5f).coerceIn(
                0f,
                max(0f, canvasHeight - sprite.height.toFloat()),
            )

            // 1. 先绘制完整底图精灵
            canvas.drawImage(sprite.baseImage, drawLeft, drawTop, null)

            if (mode == KaraokeMode.OFF || cleanCue.isBlank() || clampedProgress <= 0.001f) {
                return
            }

            when (mode) {
                KaraokeMode.SWEEP -> drawKaraokeSweep(canvas, sprite, drawLeft, drawTop, clampedProgress)
                KaraokeMode.WORD_POP -> drawKaraokeWordPop(
                    canvas = canvas,
                    sprite = sprite,
                    drawLeft = drawLeft,
                    drawTop = drawTop,
                    progress = clampedProgress,
                    highlightColorArgb = highlightColorArgb,
                    fontSizePx = safeFs,
                )
                KaraokeMode.OFF -> Unit
            }
        }
    }

    // ───────────────────── 内部排版与分层绘制 ─────────────────────

    private data class OverlayLayoutMetrics(
        val layoutWidth: Float,
        val textWidth: Float,
        val textHeight: Float,
        val padX: Float,
        val padY: Float,
        val effectBleed: Float,
        val boxWidth: Float,
        val boxHeight: Float,
        val totalWidth: Float,
        val totalHeight: Float,
    )

    private fun measureOverlayLayout(spec: FancyTextStyleSpec): OverlayLayoutMetrics {
        val effectBleed = computeEffectBleed(spec)
        val hasBg = spec.bgAlpha > 0.01f
        val padX = if (hasBg) max(spec.fontSizePx * 0.55f, 14f) else 0f
        val padY = if (hasBg) max(spec.fontSizePx * 0.28f, 8f) else 0f
        val innerMaxW = (spec.maxWidthPx.toFloat() - padX * 2f - effectBleed * 2f).coerceAtLeast(spec.fontSizePx * 1.2f)

        val (measuredW, measuredH) = Paint().use { measurePaint ->
            measurePaint.isAntiAlias = true
            measurePaint.color = 0xFFFFFFFF.toInt()
            buildParagraph(spec.text, spec.fontSizePx, spec.fontWeight, measurePaint, innerMaxW).use { para ->
                val actualW = min(para.maxIntrinsicWidth, innerMaxW).coerceAtLeast(1f)
                actualW to para.height.coerceAtLeast(spec.fontSizePx)
            }
        }
        val boxW = measuredW + padX * 2f
        val boxH = measuredH + padY * 2f
        val totalW = boxW + effectBleed * 2f
        val totalH = boxH + effectBleed * 2f
        return OverlayLayoutMetrics(
            layoutWidth = innerMaxW,
            textWidth = measuredW,
            textHeight = measuredH,
            padX = padX,
            padY = padY,
            effectBleed = effectBleed,
            boxWidth = boxW,
            boxHeight = boxH,
            totalWidth = totalW,
            totalHeight = totalH,
        )
    }

    private fun computeEffectBleed(spec: FancyTextStyleSpec): Float {
        val maxStroke = max(spec.strokeWidthPx, spec.outerStrokeWidthPx)
        val glowPad = if (spec.glowColorArgb != null && spec.glowRadiusPx > 0f) spec.glowRadiusPx * 2.1f else 0f
        val shadowPad = if (spec.shadowColorArgb != null) {
            max(kotlin.math.abs(spec.shadowOffsetXPx), kotlin.math.abs(spec.shadowOffsetYPx)) + spec.shadowBlurPx * 2f
        } else {
            0f
        }
        val borderPad = if (spec.bgBorderColorArgb != null) spec.bgBorderWidthPx else 0f
        return maxOf(maxStroke + 3f, glowPad, shadowPad, borderPad) + 4f
    }

    private fun drawOverlayInternal(
        canvas: SkiaCanvas,
        spec: FancyTextStyleSpec,
        metrics: OverlayLayoutMetrics,
        centerX: Float,
        centerY: Float,
    ) {
        val boxLeft = centerX - metrics.boxWidth * 0.5f
        val boxTop = centerY - metrics.boxHeight * 0.5f
        val paraLeft = centerX - metrics.layoutWidth * 0.5f
        val paraTop = centerY - metrics.textHeight * 0.5f

        // 1. 圆角底框 / 胶囊背景
        if (spec.bgAlpha > 0.01f) {
            val radius = min(spec.bgCornerRadiusPx, min(metrics.boxWidth, metrics.boxHeight) * 0.5f)
            val rrect = RRect.makeXYWH(boxLeft, boxTop, metrics.boxWidth, metrics.boxHeight, radius)
            Paint().use { bgPaint ->
                bgPaint.isAntiAlias = true
                bgPaint.mode = PaintMode.FILL
                bgPaint.color = withAlphaFactor(spec.bgColorArgb, spec.bgAlpha)
                canvas.drawRRect(rrect, bgPaint)
            }
            val borderCol = spec.bgBorderColorArgb
            if (borderCol != null && spec.bgBorderWidthPx > 0.1f) {
                Paint().use { borderPaint ->
                    borderPaint.isAntiAlias = true
                    borderPaint.mode = PaintMode.STROKE
                    borderPaint.strokeWidth = spec.bgBorderWidthPx
                    borderPaint.color = withAlphaFactor(borderCol, spec.bgAlpha)
                    canvas.drawRRect(rrect, borderPaint)
                }
            }
        }

        drawStyledTextLayers(
            canvas = canvas,
            spec = spec,
            text = spec.text,
            fontSizePx = spec.fontSizePx,
            fontWeight = spec.fontWeight,
            layoutWidth = metrics.layoutWidth,
            paraLeft = paraLeft,
            paraTop = paraTop,
            textHeight = metrics.textHeight,
        )
    }

    private fun drawStyledTextLayers(
        canvas: SkiaCanvas,
        spec: FancyTextStyleSpec,
        text: String,
        fontSizePx: Float,
        fontWeight: Int,
        layoutWidth: Float,
        paraLeft: Float,
        paraTop: Float,
        textHeight: Float,
    ) {
        // 2. 投影层
        val shadowCol = spec.shadowColorArgb
        if (shadowCol != null && ((shadowCol ushr 24) and 0xFF) > 0) {
            val maskFilter = if (spec.shadowBlurPx > 0.1f) {
                MaskFilter.makeBlur(FilterBlurMode.NORMAL, spec.shadowBlurPx, true)
            } else {
                null
            }
            try {
                Paint().use { shadowPaint ->
                    shadowPaint.isAntiAlias = true
                    shadowPaint.mode = PaintMode.FILL
                    shadowPaint.color = shadowCol
                    shadowPaint.maskFilter = maskFilter
                    buildParagraph(text, fontSizePx, fontWeight, shadowPaint, layoutWidth).use { p ->
                        p.paint(canvas, paraLeft + spec.shadowOffsetXPx, paraTop + spec.shadowOffsetYPx)
                    }
                }
            } finally {
                maskFilter?.close()
            }
        }

        // 3. 霓虹外发光双层（大范围柔光 + 紧致亮核）
        val glowCol = spec.glowColorArgb
        if (glowCol != null && spec.glowRadiusPx > 0.2f) {
            drawGlowPass(
                canvas = canvas,
                text = text,
                fontSizePx = fontSizePx,
                fontWeight = fontWeight,
                layoutWidth = layoutWidth,
                paraLeft = paraLeft,
                paraTop = paraTop,
                colorArgb = withAlphaFactor(glowCol, 0.65f),
                blurSigma = spec.glowRadiusPx,
                strokeWidth = spec.glowRadiusPx * 0.45f,
            )
            drawGlowPass(
                canvas = canvas,
                text = text,
                fontSizePx = fontSizePx,
                fontWeight = fontWeight,
                layoutWidth = layoutWidth,
                paraLeft = paraLeft,
                paraTop = paraTop,
                colorArgb = withAlphaFactor(glowCol, 0.92f),
                blurSigma = (spec.glowRadiusPx * 0.42f).coerceAtLeast(1.2f),
                strokeWidth = spec.glowRadiusPx * 0.18f,
            )
        }

        // 4. 外描边（双层描边外圈，如综艺黄黑 / 高能红黄）
        val outerCol = spec.outerStrokeColorArgb
        if (outerCol != null && spec.outerStrokeWidthPx > 0.1f) {
            Paint().use { outerPaint ->
                outerPaint.isAntiAlias = true
                outerPaint.mode = PaintMode.STROKE
                outerPaint.strokeJoin = PaintStrokeJoin.ROUND
                outerPaint.strokeCap = PaintStrokeCap.ROUND
                outerPaint.strokeWidth = spec.outerStrokeWidthPx * 2f
                outerPaint.color = outerCol
                buildParagraph(text, fontSizePx, fontWeight, outerPaint, layoutWidth).use { p ->
                    p.paint(canvas, paraLeft, paraTop)
                }
            }
        }

        // 5. 内描边
        if (spec.strokeWidthPx > 0.1f) {
            Paint().use { strokePaint ->
                strokePaint.isAntiAlias = true
                strokePaint.mode = PaintMode.STROKE
                strokePaint.strokeJoin = PaintStrokeJoin.ROUND
                strokePaint.strokeCap = PaintStrokeCap.ROUND
                strokePaint.strokeWidth = spec.strokeWidthPx * 2f
                strokePaint.color = spec.strokeColorArgb
                buildParagraph(text, fontSizePx, fontWeight, strokePaint, layoutWidth).use { p ->
                    p.paint(canvas, paraLeft, paraTop)
                }
            }
        }

        // 6. 主填充（纯色或垂直渐变）
        val gradEnd = spec.gradientEndColorArgb
        val gradientShader = if (gradEnd != null) {
            Shader.makeLinearGradient(
                0f,
                paraTop,
                0f,
                paraTop + textHeight.coerceAtLeast(1f),
                intArrayOf(spec.primaryColorArgb, gradEnd),
            )
        } else {
            null
        }
        try {
            Paint().use { fillPaint ->
                fillPaint.isAntiAlias = true
                fillPaint.mode = PaintMode.FILL
                fillPaint.color = spec.primaryColorArgb
                if (gradientShader != null) {
                    fillPaint.shader = gradientShader
                }
                buildParagraph(text, fontSizePx, fontWeight, fillPaint, layoutWidth).use { p ->
                    p.paint(canvas, paraLeft, paraTop)
                }
            }
        } finally {
            gradientShader?.close()
        }
    }

    private fun drawGlowPass(
        canvas: SkiaCanvas,
        text: String,
        fontSizePx: Float,
        fontWeight: Int,
        layoutWidth: Float,
        paraLeft: Float,
        paraTop: Float,
        colorArgb: Int,
        blurSigma: Float,
        strokeWidth: Float,
    ) {
        val blur = MaskFilter.makeBlur(FilterBlurMode.NORMAL, blurSigma, true)
        try {
            Paint().use { glowPaint ->
                glowPaint.isAntiAlias = true
                glowPaint.mode = PaintMode.STROKE_AND_FILL
                glowPaint.strokeJoin = PaintStrokeJoin.ROUND
                glowPaint.strokeCap = PaintStrokeCap.ROUND
                glowPaint.strokeWidth = strokeWidth
                glowPaint.color = colorArgb
                glowPaint.maskFilter = blur
                buildParagraph(text, fontSizePx, fontWeight, glowPaint, layoutWidth).use { p ->
                    p.paint(canvas, paraLeft, paraTop)
                }
            }
        } finally {
            blur.close()
        }
    }

    private fun buildKaraokeSprite(
        cueText: String,
        translationText: String?,
        preset: FancyTextPreset,
        fontSizePx: Float,
        primaryColorArgb: Int,
        highlightColorArgb: Int,
        bgAlpha: Float,
        maxWidthPx: Int,
    ): CachedKaraokeSprite {
        val baseSpec = FancyTextStyleSpec.forPreset(
            text = cueText.ifBlank { translationText.orEmpty() },
            preset = preset,
            fontSizePx = fontSizePx,
            primaryColorArgb = primaryColorArgb,
            bgAlpha = bgAlpha,
            maxWidthPx = maxWidthPx,
            highlightColorArgb = highlightColorArgb,
        )
        val effectBleed = computeEffectBleed(baseSpec)
        val hasBg = baseSpec.bgAlpha > 0.01f
        val padX = if (hasBg) max(fontSizePx * 0.52f, 14f) else 0f
        val padY = if (hasBg) max(fontSizePx * 0.26f, 8f) else 0f
        val innerMaxW = (maxWidthPx.toFloat() - padX * 2f - effectBleed * 2f).coerceAtLeast(fontSizePx * 1.5f)
        val transFontSize = (fontSizePx * 0.74f).coerceAtLeast(12f)
        val lineGap = if (cueText.isNotBlank() && translationText != null) fontSizePx * 0.22f else 0f

        var primaryW = 0f
        var primaryH = 0f
        var transW = 0f
        var transH = 0f
        val rawTokenRects = ArrayList<Pair<KaraokeTokenSpan, List<Rect>>>()

        Paint().use { measurePaint ->
            measurePaint.isAntiAlias = true
            measurePaint.color = 0xFFFFFFFF.toInt()
            if (cueText.isNotBlank()) {
                buildParagraph(cueText, fontSizePx, baseSpec.fontWeight, measurePaint, innerMaxW).use { para ->
                    primaryW = min(para.maxIntrinsicWidth, innerMaxW).coerceAtLeast(1f)
                    primaryH = para.height.coerceAtLeast(fontSizePx)
                    val spans = computeKaraokeCharTimings(cueText, 0L, KARAOKE_TIMELINE_UNIT_MS)
                    for (span in spans) {
                        val boxes = runCatching {
                            para.getRectsForRange(
                                span.startIndex,
                                span.endIndex,
                                RectHeightMode.TIGHT,
                                RectWidthMode.TIGHT,
                            ).map { it.rect }.filter { it.width > 0f && it.height > 0f }
                        }.getOrDefault(emptyList())
                        rawTokenRects.add(span to boxes)
                    }
                }
            }
            if (translationText != null) {
                buildParagraph(translationText, transFontSize, FontWeight.MEDIUM, measurePaint, innerMaxW).use { para ->
                    transW = min(para.maxIntrinsicWidth, innerMaxW).coerceAtLeast(1f)
                    transH = para.height.coerceAtLeast(transFontSize)
                }
            }
        }

        val contentW = max(primaryW, transW).coerceAtLeast(1f)
        val contentH = (primaryH + lineGap + transH).coerceAtLeast(fontSizePx)
        val boxW = contentW + padX * 2f
        val boxH = contentH + padY * 2f
        val surfW = max(2, ceil(boxW + effectBleed * 2f).toInt())
        val surfH = max(2, ceil(boxH + effectBleed * 2f).toInt())

        val centerX = surfW * 0.5f
        val boxLeft = centerX - boxW * 0.5f
        val boxTop = (surfH - boxH) * 0.5f
        val paraLeft = centerX - innerMaxW * 0.5f
        val primaryTop = boxTop + padY
        val transTop = primaryTop + primaryH + lineGap

        // 将段落坐标转换到精灵位图坐标
        val tokenGeometries = rawTokenRects.map { (span, rects) ->
            val shifted = rects.map { r ->
                Rect.makeLTRB(
                    paraLeft + r.left,
                    primaryTop + r.top,
                    paraLeft + r.right,
                    primaryTop + r.bottom,
                )
            }
            TokenGeometry(span, shifted)
        }
        val primaryAreaRect = Rect.makeXYWH(
            max(0f, centerX - primaryW * 0.5f - effectBleed),
            max(0f, primaryTop - effectBleed),
            min(surfW.toFloat(), primaryW + effectBleed * 2f),
            min(surfH.toFloat(), primaryH + effectBleed * 2f),
        )

        val transSpec = FancyTextStyleSpec.forPreset(
            text = translationText.orEmpty(),
            preset = if (preset == FancyTextPreset.CREAM_ROUND) FancyTextPreset.CREAM_ROUND else FancyTextPreset.CINEMA_WHITE,
            fontSizePx = transFontSize,
            primaryColorArgb = if (preset == FancyTextPreset.CREAM_ROUND) 0xFF6B442A.toInt() else 0xFFEAEFF5.toInt(),
            bgAlpha = 0f,
            maxWidthPx = maxWidthPx,
        ).copy(bgAlpha = 0f)

        val highlightSpec = baseSpec.copy(
            primaryColorArgb = highlightColorArgb,
            gradientEndColorArgb = blendArgb(highlightColorArgb, 0xFFFFFFFF.toInt(), 0.28f),
            glowColorArgb = withAlphaFactor(highlightColorArgb, 0.85f),
            glowRadiusPx = max(baseSpec.glowRadiusPx, (fontSizePx * 0.16f).coerceAtLeast(3.0f)),
            bgAlpha = 0f,
        )

        // 生成底图精灵（含背景底框 + 原文字 + 译文字）
        val baseImage = renderSpriteSurface(surfW, surfH) { c ->
            if (baseSpec.bgAlpha > 0.01f) {
                val radius = min(baseSpec.bgCornerRadiusPx, min(boxW, boxH) * 0.5f)
                val rrect = RRect.makeXYWH(boxLeft, boxTop, boxW, boxH, radius)
                Paint().use { bgPaint ->
                    bgPaint.isAntiAlias = true
                    bgPaint.mode = PaintMode.FILL
                    bgPaint.color = withAlphaFactor(baseSpec.bgColorArgb, baseSpec.bgAlpha)
                    c.drawRRect(rrect, bgPaint)
                }
                val borderCol = baseSpec.bgBorderColorArgb
                if (borderCol != null && baseSpec.bgBorderWidthPx > 0.1f) {
                    Paint().use { borderPaint ->
                        borderPaint.isAntiAlias = true
                        borderPaint.mode = PaintMode.STROKE
                        borderPaint.strokeWidth = baseSpec.bgBorderWidthPx
                        borderPaint.color = withAlphaFactor(borderCol, baseSpec.bgAlpha)
                        c.drawRRect(rrect, borderPaint)
                    }
                }
            }
            if (cueText.isNotBlank()) {
                drawStyledTextLayers(
                    canvas = c,
                    spec = baseSpec,
                    text = cueText,
                    fontSizePx = fontSizePx,
                    fontWeight = baseSpec.fontWeight,
                    layoutWidth = innerMaxW,
                    paraLeft = paraLeft,
                    paraTop = primaryTop,
                    textHeight = primaryH,
                )
            }
            if (translationText != null) {
                drawStyledTextLayers(
                    canvas = c,
                    spec = transSpec,
                    text = translationText,
                    fontSizePx = transFontSize,
                    fontWeight = FontWeight.MEDIUM,
                    layoutWidth = innerMaxW,
                    paraLeft = paraLeft,
                    paraTop = transTop,
                    textHeight = transH,
                )
            }
        }

        // 生成高亮精灵（同尺寸、同字形对齐，仅绘制高亮主文层以便无痕裁切扫色/逐词弹跳）
        val highlightImage = try {
            renderSpriteSurface(surfW, surfH) { c ->
                if (cueText.isNotBlank()) {
                    drawStyledTextLayers(
                        canvas = c,
                        spec = highlightSpec,
                        text = cueText,
                        fontSizePx = fontSizePx,
                        fontWeight = baseSpec.fontWeight,
                        layoutWidth = innerMaxW,
                        paraLeft = paraLeft,
                        paraTop = primaryTop,
                        textHeight = primaryH,
                    )
                }
            }
        } catch (t: Throwable) {
            runCatching { baseImage.close() }
            throw t
        }

        return CachedKaraokeSprite(
            width = surfW,
            height = surfH,
            baseImage = baseImage,
            highlightImage = highlightImage,
            tokenGeometries = tokenGeometries,
            primaryAreaRect = primaryAreaRect,
        )
    }

    private fun drawKaraokeSweep(
        canvas: SkiaCanvas,
        sprite: CachedKaraokeSprite,
        drawLeft: Float,
        drawTop: Float,
        progress: Float,
    ) {
        val tMs = (progress * KARAOKE_TIMELINE_UNIT_MS).roundToLong().coerceIn(0L, KARAOKE_TIMELINE_UNIT_MS)
        val hasMeasuredBoxes = sprite.tokenGeometries.any { it.rects.isNotEmpty() }
        if (!hasMeasuredBoxes) {
            val clipW = sprite.primaryAreaRect.width * progress
            if (clipW <= 0.5f) return
            val saved = canvas.save()
            try {
                canvas.clipRect(
                    Rect.makeXYWH(
                        drawLeft + sprite.primaryAreaRect.left,
                        drawTop + sprite.primaryAreaRect.top,
                        clipW,
                        sprite.primaryAreaRect.height,
                    ),
                )
                canvas.drawImage(sprite.highlightImage, drawLeft, drawTop, null)
            } finally {
                canvas.restoreToCount(saved)
            }
            return
        }

        // 将每个已播放或部分播放的词元矩形按行合并，避免行间描边被截断
        val bleed = 12f
        val lineRevealMap = LinkedHashMap<Int, FloatArray>() // lineKey -> [minL, top, maxR, bottom]
        for (geo in sprite.tokenGeometries) {
            if (geo.rects.isEmpty()) continue
            val span = geo.span
            val ratio = when {
                tMs >= span.endMs -> 1f
                tMs <= span.startMs -> 0f
                else -> ((tMs - span.startMs).toFloat() / max(1L, span.endMs - span.startMs).toFloat()).coerceIn(0f, 1f)
            }
            if (ratio <= 0f) continue
            for (r in geo.rects) {
                val revealRight = r.left + r.width * ratio
                val lineKey = (r.top / 8f).roundToInt()
                val bounds = lineRevealMap.getOrPut(lineKey) {
                    floatArrayOf(r.left - bleed, r.top - bleed, revealRight + bleed * 0.25f, r.bottom + bleed)
                }
                bounds[0] = min(bounds[0], r.left - bleed)
                bounds[1] = min(bounds[1], r.top - bleed)
                bounds[2] = max(bounds[2], revealRight + if (ratio >= 0.999f) bleed else 1f)
                bounds[3] = max(bounds[3], r.bottom + bleed)
            }
        }

        for (b in lineRevealMap.values) {
            val saved = canvas.save()
            try {
                canvas.clipRect(
                    Rect.makeLTRB(
                        drawLeft + b[0],
                        drawTop + b[1],
                        drawLeft + b[2],
                        drawTop + b[3],
                    ),
                )
                canvas.drawImage(sprite.highlightImage, drawLeft, drawTop, null)
            } finally {
                canvas.restoreToCount(saved)
            }
        }
    }

    private fun drawKaraokeWordPop(
        canvas: SkiaCanvas,
        sprite: CachedKaraokeSprite,
        drawLeft: Float,
        drawTop: Float,
        progress: Float,
        highlightColorArgb: Int,
        fontSizePx: Float,
    ) {
        val tMs = (progress * KARAOKE_TIMELINE_UNIT_MS).roundToLong().coerceIn(0L, KARAOKE_TIMELINE_UNIT_MS)
        val speakable = sprite.tokenGeometries.filter { !it.span.isWhitespace && it.rects.isNotEmpty() }
        if (speakable.isEmpty()) {
            drawKaraokeSweep(canvas, sprite, drawLeft, drawTop, progress)
            return
        }

        val activeGeo = speakable.firstOrNull { tMs in it.span.startMs..it.span.endMs }
            ?: if (progress >= 0.99f) speakable.last() else speakable.lastOrNull { tMs >= it.span.startMs }
            ?: return

        // 1. 先给已走过的词元着淡高亮
        val bleed = 8f
        for (geo in speakable) {
            if (geo === activeGeo) break
            if (tMs < geo.span.startMs) break
            for (r in geo.rects) {
                val saved = canvas.save()
                try {
                    canvas.clipRect(
                        Rect.makeLTRB(
                            drawLeft + r.left - bleed,
                            drawTop + r.top - bleed,
                            drawLeft + r.right + bleed,
                            drawTop + r.bottom + bleed,
                        ),
                    )
                    canvas.drawImage(sprite.highlightImage, drawLeft, drawTop, null)
                } finally {
                    canvas.restoreToCount(saved)
                }
            }
        }

        // 2. 当前活跃词元：柔和圆角高亮胶囊底 + 弹性微放大弹跳
        val localFrac = if (activeGeo.span.endMs > activeGeo.span.startMs) {
            ((tMs - activeGeo.span.startMs).toFloat() / (activeGeo.span.endMs - activeGeo.span.startMs).toFloat())
                .coerceIn(0f, 1f)
        } else {
            0.5f
        }
        val popScale = 1f + 0.085f * sin(PI * localFrac).toFloat()
        val padX = (fontSizePx * 0.16f).coerceAtLeast(4f)
        val padY = (fontSizePx * 0.09f).coerceAtLeast(2.5f)
        val corner = (fontSizePx * 0.24f).coerceAtLeast(5f)

        for (r in activeGeo.rects) {
            val pillLeft = drawLeft + r.left - padX
            val pillTop = drawTop + r.top - padY
            val pillW = r.width + padX * 2f
            val pillH = r.height + padY * 2f
            val wordCx = drawLeft + (r.left + r.right) * 0.5f
            val wordCy = drawTop + (r.top + r.bottom) * 0.5f

            val saved = canvas.save()
            try {
                canvas.translate(wordCx, wordCy)
                canvas.scale(popScale, popScale)
                canvas.translate(-wordCx, -wordCy)

                Paint().use { pillPaint ->
                    pillPaint.isAntiAlias = true
                    pillPaint.mode = PaintMode.FILL
                    pillPaint.color = withAlphaFactor(highlightColorArgb, 0.30f)
                    canvas.drawRRect(RRect.makeXYWH(pillLeft, pillTop, pillW, pillH, corner), pillPaint)
                }

                canvas.clipRect(
                    Rect.makeLTRB(
                        drawLeft + r.left - bleed,
                        drawTop + r.top - bleed,
                        drawLeft + r.right + bleed,
                        drawTop + r.bottom + bleed,
                    ),
                )
                canvas.drawImage(sprite.highlightImage, drawLeft, drawTop, null)
            } finally {
                canvas.restoreToCount(saved)
            }
        }
    }

    private fun renderSpriteSurface(width: Int, height: Int, draw: (SkiaCanvas) -> Unit): SkiaImage {
        val surface = Surface.makeRasterN32Premul(max(2, width), max(2, height))
        return try {
            val c = surface.canvas
            c.clear(0)
            draw(c)
            surface.makeImageSnapshot()
        } finally {
            surface.close()
        }
    }

    private fun renderEmptyImage(): RenderedFancyText {
        val surface = Surface.makeRasterN32Premul(2, 2)
        return try {
            surface.canvas.clear(0)
            val snap = surface.makeImageSnapshot()
            val bytes = try {
                snap.encodeToData(EncodedImageFormat.PNG, 100)?.use { it.bytes } ?: ByteArray(0)
            } catch (t: Throwable) {
                runCatching { snap.close() }
                throw t
            }
            RenderedFancyText(2, 2, bytes, snap)
        } finally {
            surface.close()
        }
    }

    private fun buildParagraph(
        text: String,
        sizePx: Float,
        fontWeight: Int,
        foreground: Paint,
        layoutWidth: Float,
    ): Paragraph = ParagraphStyle().use { paraStyle ->
        paraStyle.alignment = Alignment.CENTER
        TextStyle().use { textStyle ->
            textStyle.setFontFamilies(preferredFontFamilies)
            textStyle.setFontSize(sizePx)
            textStyle.setFontStyle(FontStyle(fontWeight, FontWidth.NORMAL, FontSlant.UPRIGHT))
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
}

private fun withAlphaFactor(argb: Int, factor: Float): Int {
    val baseA = (argb ushr 24) and 0xFF
    val newA = (baseA * factor.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
    return (newA shl 24) or (argb and 0x00FFFFFF)
}

private fun blendArgb(c1: Int, c2: Int, t: Float): Int {
    val k = t.coerceIn(0f, 1f)
    val a = (((c1 ushr 24) and 0xFF) * (1f - k) + ((c2 ushr 24) and 0xFF) * k).roundToInt().coerceIn(0, 255)
    val r = (((c1 ushr 16) and 0xFF) * (1f - k) + ((c2 ushr 16) and 0xFF) * k).roundToInt().coerceIn(0, 255)
    val g = (((c1 ushr 8) and 0xFF) * (1f - k) + ((c2 ushr 8) and 0xFF) * k).roundToInt().coerceIn(0, 255)
    val b = ((c1 and 0xFF) * (1f - k) + (c2 and 0xFF) * k).roundToInt().coerceIn(0, 255)
    return (a shl 24) or (r shl 16) or (g shl 8) or b
}
