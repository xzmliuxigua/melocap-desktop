package com.liverec.desktop.danmaku

import com.liverec.desktop.core.AppIdentity
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 把抓下来的弹幕导出成 ASS 字幕和 B站 XML。
 *
 * ## 为什么是这两个格式
 *
 * **ASS** 是唯一能「跟着视频跑」的：弹幕要横向滚动，只有 ASS 的 `\move` 能做到。
 * 导出成 SRT 的话每条弹幕只能定在某个位置不动，那不是弹幕。
 *
 * **XML** 是为了「传出去」：B站 的 XML 弹幕格式是事实标准，第三方工具都吃它。
 */
object DanmakuExport {

    /**
     * 生成 ASS 字幕。
     *
     * @param items 本场全部弹幕，时间偏移是相对视频时间轴零点的毫秒数
     * @param width 视频宽度，即 ASS 的 `PlayResX`
     * @param height 视频高度，即 ASS 的 `PlayResY`
     * @param title 写进 `Title` 字段的标题，通常是房间标题
     * @param style 统一弹幕样式配置（字号倍率、不透明度、区域占比、速度、开关）
     * @param filter 可选弹幕过滤配置（传入非空时在排轨前执行统一过滤）
     */
    fun toAss(
        items: List<DanmakuItem>,
        width: Int,
        height: Int,
        title: String = "",
        style: DanmakuStyleConfig = DanmakuStyleConfig(),
        filter: DanmakuFilterConfig? = null,
    ): String {
        val safeWidth = width.coerceAtLeast(1)
        val safeHeight = height.coerceAtLeast(1)
        val safeStyle = style.sanitized()
        val prepared = if (filter != null) DanmakuFilter.apply(items, filter) else items

        val fontSizePx = DanmakuLayout.fontSizeFor(safeHeight.toFloat(), safeStyle.fontScale)
        val fontSize = DanmakuLayout.fontSizeFor(safeHeight, safeStyle.fontScale)
        val laneHeight = fontSizePx * DanmakuLayout.LANE_SPACING
        val topMargin = DanmakuLayout.topMarginFor(fontSizePx)
        val laneCount = DanmakuLayout.laneCountFor(safeHeight.toFloat(), laneHeight, safeStyle.areaRatio, topMargin)
        val travelMillis = DanmakuLayout.travelMillisFor(safeStyle.speedFactor)
        val primaryAlpha = DanmakuLayout.assAlphaHex(safeStyle.opacity)
        val outlineAlpha = DanmakuLayout.assAlphaHex(safeStyle.opacity * DanmakuLayout.OUTLINE_ALPHA_FACTOR)
        val backAlpha = DanmakuLayout.assAlphaHex(safeStyle.opacity * DanmakuLayout.BACK_ALPHA_FACTOR)
        val outlineWidth = DanmakuLayout.outlineWidthFor(fontSizePx).coerceAtLeast(1f)

        val sorted = prepared.filter { item ->
            item.text.isNotEmpty() && when (item.kind) {
                DanmakuKind.SUPER_CHAT -> safeStyle.showSuperChat
                else -> safeStyle.showNormal
            }
        }.sortedBy { it.atMillis }
        val times = LongArray(sorted.size) { sorted[it].atMillis }
        val texts = Array(sorted.size) { escapeAss(sorted[it].text) }
        val widths = FloatArray(sorted.size) { estimateTextWidth(texts[it], fontSizePx) }

        val lanes = DanmakuLayout.assignLanes(
            times = times,
            widths = widths,
            laneCount = laneCount,
            viewWidthPx = safeWidth.toFloat(),
            gapPx = fontSizePx * DanmakuLayout.GAP_EM,
            travelMillis = travelMillis,
        )

        val out = StringBuilder(1024 + sorted.size * 96)
        out.append("[Script Info]\n")
        out.append("; 由「").append(AppIdentity.NAME).append("」从本场弹幕生成\n")
        out.append("; 共 ").append(sorted.size).append(" 条，排上轨道 ")
            .append(lanes.count { it != DanmakuLayout.NO_LANE }).append(" 条\n")
        out.append("Title: ").append(title.replace('\n', ' ').replace('\r', ' ')).append('\n')
        out.append("ScriptType: v4.00+\n")
        out.append("Collisions: Normal\n")
        out.append("PlayResX: ").append(safeWidth).append('\n')
        out.append("PlayResY: ").append(safeHeight).append('\n')
        out.append("WrapStyle: 2\n")
        out.append("ScaledBorderAndShadow: yes\n")
        out.append('\n')

        out.append("[V4+ Styles]\n")
        out.append(
            "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, " +
                "BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, " +
                "BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n"
        )
        out.append("Style: Danmaku,Microsoft YaHei,").append(fontSize)
            .append(",&H").append(primaryAlpha).append("FFFFFF")
            .append(",&H").append(primaryAlpha).append("FFFFFF")
            .append(",&H").append(outlineAlpha).append("000000")
            .append(",&H").append(backAlpha).append("000000,")
            .append("0,0,0,0,100,100,0,0,1,")
            .append(fmt(outlineWidth)).append(",0,7,0,0,0,1\n")
        out.append('\n')

        out.append("[Events]\n")
        out.append(
            "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
        )

        for (i in sorted.indices) {
            val lane = lanes[i]
            if (lane == DanmakuLayout.NO_LANE) continue
            val item = sorted[i]
            val start = item.atMillis
            val end = start + travelMillis
            val y = topMargin + lane * laneHeight
            val textWidth = widths[i]

            out.append("Dialogue: 0,")
                .append(assTime(start)).append(',').append(assTime(end))
                .append(",Danmaku,,0,0,0,,")
                .append("{\\an7\\move(")
                .append(safeWidth).append(',').append(fmt(y)).append(',')
                .append(fmt(-textWidth)).append(',').append(fmt(y))
                .append(")\\c").append(assInlineColor(rgbFor(item.kind)))
                .append('}')
                .append(texts[i])
                .append('\n')
        }

        return out.toString()
    }

    /**
     * 生成支持「普通滚动弹幕 / 左下角 SC 醒目留言浮层卡」独立开关的 ASS 字幕。
     * 用于播放器快捷切片和剪辑压制；原 [toAss] 保持向后兼容。
     */
    fun toCombinedAss(
        items: List<DanmakuItem>,
        width: Int,
        height: Int,
        title: String = "",
        includeNormal: Boolean = true,
        includeSuperChat: Boolean = true,
        style: DanmakuStyleConfig = DanmakuStyleConfig(),
        filter: DanmakuFilterConfig? = null,
    ): String {
        val safeWidth = width.coerceAtLeast(1)
        val safeHeight = height.coerceAtLeast(1)
        val safeStyle = style.sanitized()
        val effectiveNormal = includeNormal && safeStyle.showNormal
        val effectiveSuperChat = includeSuperChat && safeStyle.showSuperChat
        val prepared = if (filter != null) DanmakuFilter.apply(items, filter) else items

        val fontSizePx = DanmakuLayout.fontSizeFor(safeHeight.toFloat(), safeStyle.fontScale)
        val fontSize = DanmakuLayout.fontSizeFor(safeHeight, safeStyle.fontScale)
        val laneHeight = fontSizePx * DanmakuLayout.LANE_SPACING
        val topMargin = DanmakuLayout.topMarginFor(fontSizePx)
        val laneCount = DanmakuLayout.laneCountFor(safeHeight.toFloat(), laneHeight, safeStyle.areaRatio, topMargin)
        val travelMillis = DanmakuLayout.travelMillisFor(safeStyle.speedFactor)
        val primaryAlpha = DanmakuLayout.assAlphaHex(safeStyle.opacity)
        val outlineAlpha = DanmakuLayout.assAlphaHex(safeStyle.opacity * DanmakuLayout.OUTLINE_ALPHA_FACTOR)
        val backAlpha = DanmakuLayout.assAlphaHex(safeStyle.opacity * DanmakuLayout.BACK_ALPHA_FACTOR)
        val outlineWidth = DanmakuLayout.outlineWidthFor(fontSizePx).coerceAtLeast(1f)

        val normalItems = if (effectiveNormal) {
            prepared.filter { it.text.isNotEmpty() && it.kind != DanmakuKind.SUPER_CHAT }.sortedBy { it.atMillis }
        } else emptyList()

        val times = LongArray(normalItems.size) { normalItems[it].atMillis }
        val texts = Array(normalItems.size) { escapeAss(normalItems[it].text) }
        val widths = FloatArray(normalItems.size) { estimateTextWidth(texts[it], fontSizePx) }
        val lanes = DanmakuLayout.assignLanes(
            times = times,
            widths = widths,
            laneCount = laneCount,
            viewWidthPx = safeWidth.toFloat(),
            gapPx = fontSizePx * DanmakuLayout.GAP_EM,
            travelMillis = travelMillis,
        )

        val out = StringBuilder(1024 + normalItems.size * 96)
        out.append("[Script Info]\n")
        out.append("; 由「").append(AppIdentity.NAME).append("」从本场弹幕生成\n")
        out.append("Title: ").append(title.replace('\n', ' ').replace('\r', ' ')).append('\n')
        out.append("ScriptType: v4.00+\n")
        out.append("Collisions: Normal\n")
        out.append("PlayResX: ").append(safeWidth).append('\n')
        out.append("PlayResY: ").append(safeHeight).append('\n')
        out.append("WrapStyle: 2\n")
        out.append("ScaledBorderAndShadow: yes\n\n")

        out.append("[V4+ Styles]\n")
        out.append(
            "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, " +
                "BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, " +
                "BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n"
        )
        out.append("Style: Danmaku,Microsoft YaHei,").append(fontSize)
            .append(",&H").append(primaryAlpha).append("FFFFFF")
            .append(",&H").append(primaryAlpha).append("FFFFFF")
            .append(",&H").append(outlineAlpha).append("000000")
            .append(",&H").append(backAlpha).append("000000,")
            .append("0,0,0,0,100,100,0,0,1,")
            .append(fmt(outlineWidth)).append(",0,7,0,0,0,1\n")
        out.append("Style: SuperChatText,Microsoft YaHei,").append(fontSize)
            .append(",&H").append(primaryAlpha).append("FFFFFF")
            .append(",&H").append(primaryAlpha).append("FFFFFF")
            .append(",&H").append(outlineAlpha).append("000000")
            .append(",&H").append(backAlpha).append("000000,")
            .append("0,0,0,0,100,100,0,0,1,0,0,7,0,0,0,1\n\n")

        out.append("[Events]\n")
        out.append("Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n")

        for (i in normalItems.indices) {
            val lane = lanes[i]
            if (lane == DanmakuLayout.NO_LANE) continue
            val item = normalItems[i]
            val rawStart = item.atMillis
            val rawEnd = rawStart + travelMillis
            if (rawEnd <= 0L) continue
            val start = rawStart.coerceAtLeast(0L)
            val y = topMargin + lane * laneHeight
            val textWidth = widths[i]
            val startX = if (rawStart < 0L) {
                val elapsedRatio = (-rawStart).toDouble() / travelMillis.toDouble()
                (safeWidth - elapsedRatio * (safeWidth + textWidth)).toFloat()
            } else {
                safeWidth.toFloat()
            }

            out.append("Dialogue: 0,")
                .append(assTime(start)).append(',').append(assTime(rawEnd))
                .append(",Danmaku,,0,0,0,,")
                .append("{\\an7\\move(")
                .append(fmt(startX)).append(',').append(fmt(y)).append(',')
                .append(fmt(-textWidth)).append(',').append(fmt(y))
                .append(")\\c").append(assInlineColor(rgbFor(item.kind)))
                .append('}')
                .append(texts[i])
                .append('\n')
        }

        if (effectiveSuperChat) {
            appendSuperChatEvents(out, prepared, safeWidth, safeHeight, safeStyle)
        }
        return out.toString()
    }

    internal fun appendSuperChatEvents(
        out: StringBuilder,
        items: List<DanmakuItem>,
        width: Int,
        height: Int,
        style: DanmakuStyleConfig = DanmakuStyleConfig(),
    ) {
        val scItems = items.filter { it.kind == DanmakuKind.SUPER_CHAT && it.text.isNotBlank() }
        if (scItems.isEmpty()) return

        val safeStyle = style.sanitized()
        val bounds = sortedSetOf<Long>()
        scItems.forEach { sc ->
            val start = sc.atMillis.coerceAtLeast(0L)
            val end = start + SuperChatLogic.effectiveHoldMillis(sc)
            if (end > start) {
                bounds += start
                bounds += end
            }
        }
        val pts = bounds.toList()
        if (pts.size < 2) return

        val metrics = DanmakuLayout.superChatMetricsFor(width.toFloat(), height.toFloat(), safeStyle.fontScale)
        val scale = metrics.scale
        val cardWidth = metrics.cardWidth
        val xLeft = metrics.xLeft
        val yBottomStart = metrics.yBottomStart
        val cardGap = metrics.cardGap
        val headerH = metrics.headerHeight
        val bodyPadX = metrics.bodyPadX
        val bodyPadY = metrics.bodyPadY
        val fontSizePx = metrics.fontSizePx
        val fontSize = fontSizePx.roundToInt().coerceAtLeast(DanmakuLayout.MIN_FONT_SIZE_PX.toInt())
        val lineHeight = metrics.lineHeightPx
        val textAlphaTag = "&H${DanmakuLayout.assAlphaHex(safeStyle.opacity)}&"

        for (pIdx in 0 until pts.lastIndex) {
            val sliceStart = pts[pIdx]
            val sliceEnd = pts[pIdx + 1]
            if (sliceEnd <= sliceStart) continue
            val active = SuperChatLogic.activeSuperChats(scItems, sliceStart, maxCount = 3)
            if (active.isEmpty()) continue

            val startStr = assTime(sliceStart)
            val endStr = assTime(sliceEnd)
            var cursorBottom = yBottomStart

            active.asReversed().forEach { sc ->
                val lines = wrapSuperChatBody(sc.text, (cardWidth - bodyPadX * 2).coerceAtLeast(24f)) { s ->
                    estimateTextWidth(s, fontSizePx)
                }
                val bodyH = lines.size * lineHeight + bodyPadY * 2
                val totalH = headerH + bodyH
                val cardTop = (cursorBottom - totalH).coerceAtLeast(0f)
                val headerBottom = cardTop + headerH
                val cardRight = xLeft + cardWidth
                val cardBottom = cardTop + totalH

                val (rawHeaderArgb, rawBodyArgb) = SuperChatLogic.tierColorsArgbFor(sc.price)
                val headerArgb = DanmakuLayout.scaleArgbAlpha(rawHeaderArgb, safeStyle.opacity)
                val bodyArgb = DanmakuLayout.scaleArgbAlpha(rawBodyArgb, safeStyle.opacity)

                // Header rectangle (Layer 1)
                out.append("Dialogue: 1,").append(startStr).append(',').append(endStr)
                    .append(",SuperChatText,,0,0,0,,{\\an7\\pos(0,0)\\bord0\\shad0")
                    .append("\\1c").append(assInlineColor(headerArgb and 0xFFFFFF))
                    .append("\\1a").append(assAlphaTag(headerArgb))
                    .append("\\p1}")
                    .append(assRectPath(xLeft, cardTop, cardRight, headerBottom))
                    .append("{\\p0}\n")

                // Body rectangle (Layer 1)
                out.append("Dialogue: 1,").append(startStr).append(',').append(endStr)
                    .append(",SuperChatText,,0,0,0,,{\\an7\\pos(0,0)\\bord0\\shad0")
                    .append("\\1c").append(assInlineColor(bodyArgb and 0xFFFFFF))
                    .append("\\1a").append(assAlphaTag(bodyArgb))
                    .append("\\p1}")
                    .append(assRectPath(xLeft, headerBottom, cardRight, cardBottom))
                    .append("{\\p0}\n")

                // Header label text (Layer 2)
                val userLabel = SuperChatLogic.ellipsizeText(
                    sc.user.ifBlank { "观众" },
                    maxWidth = (cardWidth - bodyPadX * 2 - 54f * scale).coerceAtLeast(24f),
                ) { s -> estimateTextWidth(s, fontSizePx) }
                val headerText = escapeAss("$userLabel  ${SuperChatLogic.formatPrice(sc.price)}")
                out.append("Dialogue: 2,").append(startStr).append(',').append(endStr)
                    .append(",SuperChatText,,0,0,0,,{\\an7\\pos(")
                    .append(fmt(xLeft + bodyPadX)).append(',').append(fmt(cardTop + (headerH - fontSizePx) * 0.45f))
                    .append(")\\fs").append(fontSize).append("\\b1\\c&HFFFFFF&\\1a").append(textAlphaTag).append('}')
                    .append(headerText).append('\n')

                // Body text (Layer 2)
                val bodyText = lines.joinToString("\\N") { escapeAss(it) }
                out.append("Dialogue: 2,").append(startStr).append(',').append(endStr)
                    .append(",SuperChatText,,0,0,0,,{\\an7\\pos(")
                    .append(fmt(xLeft + bodyPadX)).append(',').append(fmt(headerBottom + bodyPadY * 0.8f))
                    .append(")\\fs").append(fontSize).append("\\b0\\c&HF6F6F6&\\1a").append(textAlphaTag).append('}')
                    .append(bodyText).append('\n')

                cursorBottom = cardTop - cardGap
            }
        }
    }

    /** 先按显式换行分行，再按卡片宽度折行；ASS 和 Skia 使用相同的两行上限。 */
    internal fun wrapSuperChatBody(text: String, maxWidth: Float, measure: (String) -> Float): List<String> {
        val lines = ArrayList<String>(2)
        for (line in text.lineSequence()) {
            val remainingLines = 2 - lines.size
            if (remainingLines == 0) break
            if (line.isBlank()) {
                lines += ""
            } else {
                lines += SuperChatLogic.wrapText(line, maxWidth, remainingLines, measure)
                    .ifEmpty { listOf(line.take(24)) }
            }
        }
        return lines
    }

    internal fun assAlphaTag(argb: Int): String {
        val alpha = 255 - ((argb ushr 24) and 0xFF)
        return "&H%02X&".format(Locale.ROOT, alpha.coerceIn(0, 255))
    }

    private fun assRectPath(x1: Float, y1: Float, x2: Float, y2: Float): String {
        val l = kotlin.math.round(x1).toInt()
        val t = kotlin.math.round(y1).toInt()
        val r = kotlin.math.round(x2).toInt()
        val b = kotlin.math.round(y2).toInt()
        return "m $l $t l $r $t $r $b $l $b"
    }

    /**
     * 生成 B站 格式的 XML 弹幕。
     *
     * @param startedAtMillis 本场视频时间轴的零点（墙钟 Unix 毫秒）
     */
    fun toXml(items: List<DanmakuItem>, startedAtMillis: Long = 0L): String {
        val sorted = items.filter { it.text.isNotEmpty() }.sortedBy { it.atMillis }

        val out = StringBuilder(256 + sorted.size * 64)
        out.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        out.append("<i>\n")
        out.append("  <chatserver>chat.bilibili.com</chatserver>\n")
        out.append("  <chatid>0</chatid>\n")
        out.append("  <mission>0</mission>\n")
        out.append("  <maxlimit>").append(sorted.size).append("</maxlimit>\n")
        out.append("  <state>0</state>\n")
        out.append("  <real_name>0</real_name>\n")
        out.append("  <source>liverec</source>\n")

        for (item in sorted) {
            out.append("  <d p=\"")
                .append(seconds(item.atMillis)).append(",1,25,")
                .append(rgbFor(item.kind)).append(',')
                .append((startedAtMillis + item.atMillis) / 1000L).append(",0,")
                .append(item.uid).append(",0\">")
                .append(escapeXml(item.text))
                .append("</d>\n")
        }

        out.append("</i>\n")
        return out.toString()
    }

    internal fun estimateTextWidth(text: String, fontSize: Int): Float =
        estimateTextWidth(text, fontSize.toFloat())

    internal fun estimateTextWidth(text: String, fontSizePx: Float): Float {
        var units = 0f
        for (ch in text) {
            units += when {
                ch == ' ' -> 0.3f
                isWide(ch) -> 1f
                else -> 0.55f
            }
        }
        return units * fontSizePx
    }

    private fun isWide(ch: Char): Boolean {
        val code = ch.code
        return code in 0x1100..0x115F ||
            code in 0x2E80..0x303E ||
            code in 0x3041..0x33FF ||
            code in 0x3400..0x4DBF ||
            code in 0x4E00..0x9FFF ||
            code in 0xA000..0xA4CF ||
            code in 0xAC00..0xD7A3 ||
            code in 0xF900..0xFAFF ||
            code in 0xFE30..0xFE6F ||
            code in 0xFF00..0xFF60 ||
            code in 0xFFE0..0xFFE6
    }

    internal fun assTime(millis: Long): String {
        val centis = millis.coerceAtLeast(0L) / 10
        return "%d:%02d:%02d.%02d".format(
            Locale.ROOT,
            centis / 360_000,
            (centis / 6_000) % 60,
            (centis / 100) % 60,
            centis % 100,
        )
    }

    internal fun escapeAss(text: String): String = buildString(text.length) {
        for (ch in text) {
            append(
                when (ch) {
                    '{' -> '｛'
                    '}' -> '｝'
                    '\\' -> '＼'
                    '\n', '\r' -> ' '
                    else -> ch
                }
            )
        }
    }

    internal fun escapeXml(text: String): String = buildString(text.length) {
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                ch == '&' -> append("&amp;")
                ch == '<' -> append("&lt;")
                ch == '>' -> append("&gt;")
                ch == '"' -> append("&quot;")
                ch == '\'' -> append("&apos;")
                Character.isHighSurrogate(ch) -> {
                    if (i + 1 < text.length && Character.isLowSurrogate(text[i + 1])) {
                        append(ch)
                        append(text[i + 1])
                        i += 2
                        continue
                    }
                }
                Character.isLowSurrogate(ch) -> Unit
                ch == '\uFFFE' || ch == '\uFFFF' -> Unit
                ch.code < 0x20 && ch != '\t' && ch != '\n' && ch != '\r' -> Unit
                else -> append(ch)
            }
            i++
        }
    }

    internal fun rgbFor(kind: DanmakuKind): Int = when (kind) {
        DanmakuKind.CHAT, DanmakuKind.OTHER -> 0xFFFFFF
        DanmakuKind.GIFT -> 0xFFD54F
        DanmakuKind.SUPER_CHAT -> 0xFF8A65
        DanmakuKind.MEMBER -> 0x80DEEA
    }

    internal fun assInlineColor(rgb: Int): String = "&H%02X%02X%02X&".format(
        Locale.ROOT,
        rgb and 0xFF,
        (rgb shr 8) and 0xFF,
        (rgb shr 16) and 0xFF,
    )

    private fun fmt(value: Float): String {
        val rounded = Math.round(value * 10f) / 10f
        return if (rounded == rounded.toLong().toFloat()) {
            rounded.toLong().toString()
        } else {
            rounded.toString()
        }
    }

    private fun seconds(millis: Long): String {
        val safe = millis.coerceAtLeast(0L)
        return "%d.%03d".format(Locale.ROOT, safe / 1000L, safe % 1000L)
    }
}
