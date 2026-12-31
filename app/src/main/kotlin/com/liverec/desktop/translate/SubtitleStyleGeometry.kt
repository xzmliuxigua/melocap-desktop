package com.liverec.desktop.translate

import com.liverec.desktop.core.AppIdentity
import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.data.SubtitleAlign
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import java.util.Locale
import kotlin.math.roundToInt

/** 按 360 单位宽虚拟画面排字，与移动端 `SUBTITLE_REFERENCE_WIDTH` 完全对齐。 */
internal const val SUBTITLE_REFERENCE_WIDTH = 360f

internal data class SubtitlePlacement(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val scale: Float,
)

internal fun stepPosY(current: Int, delta: Int): Int = (current + delta).coerceIn(0, 100)

internal fun stepFontSize(current: Int, delta: Int): Int = (current + delta).coerceIn(12, 28)

internal fun formatStyleSummary(style: SubtitleStyleConfig): String =
    formatStyleSummary(style, AppLanguage.ZH_CN)

internal fun formatStyleSummary(style: SubtitleStyleConfig, language: AppLanguage): String {
    val clean = style.sanitized()
    val customPosX = clean.posXPercent
    val alignText = when {
        customPosX != null -> I18nCatalog.format(language, "自定义 {0}%", customPosX.roundToInt())
        clean.alignMode == SubtitleAlign.CENTER -> I18nCatalog.tr(language, "居中")
        clean.alignMode == SubtitleAlign.LEFT -> I18nCatalog.tr(language, "靠左")
        else -> I18nCatalog.tr(language, "靠右")
    }
    return I18nCatalog.format(
        language,
        "Y轴 {0}% · {1} · {2}sp · 底色{3}%",
        clean.posYPercent,
        alignText,
        clean.fontSizeSp,
        clean.bgOpacityPercent,
    )
}

internal fun calculateSubtitleBoxY(videoHeight: Int, posYPercent: Int, boxHeight: Float): Float {
    val clampedPercent = posYPercent.coerceIn(0, 100)
    val centerY = videoHeight * (clampedPercent / 100f)
    return (centerY - boxHeight / 2f).coerceIn(0f, (videoHeight - boxHeight).coerceAtLeast(0f))
}

internal fun calculateSubtitleBoxX(
    videoWidth: Int,
    boxWidth: Float,
    align: SubtitleAlign,
    posXPercent: Float? = null,
): Float {
    if (posXPercent != null && posXPercent.isFinite()) {
        return (videoWidth * posXPercent.coerceIn(0f, 100f) / 100f - boxWidth / 2f)
            .coerceIn(0f, (videoWidth - boxWidth).coerceAtLeast(0f))
    }
    return when (align) {
        SubtitleAlign.CENTER -> ((videoWidth - boxWidth) / 2f).coerceAtLeast(0f)
        SubtitleAlign.LEFT -> (videoWidth * 0.05f).coerceIn(0f, (videoWidth - boxWidth).coerceAtLeast(0f))
        SubtitleAlign.RIGHT -> (videoWidth * 0.95f - boxWidth).coerceIn(0f, (videoWidth - boxWidth).coerceAtLeast(0f))
    }
}

internal fun subtitlePlacement(
    frameWidth: Int,
    frameHeight: Int,
    boxWidth: Float,
    boxHeight: Float,
    style: SubtitleStyleConfig,
): SubtitlePlacement {
    if (frameWidth <= 0 || frameHeight <= 0 || !boxWidth.isFinite() || !boxHeight.isFinite() ||
        boxWidth <= 0f || boxHeight <= 0f
    ) return SubtitlePlacement(0f, 0f, 0f, 0f, 0f)

    val scale = minOf(frameWidth / SUBTITLE_REFERENCE_WIDTH, frameWidth / boxWidth, frameHeight / boxHeight)
    val width = (boxWidth * scale).coerceAtMost(frameWidth.toFloat())
    val height = (boxHeight * scale).coerceAtMost(frameHeight.toFloat())
    val clean = style.sanitized()
    return SubtitlePlacement(
        left = calculateSubtitleBoxX(frameWidth, width, clean.alignMode, clean.posXPercent),
        top = calculateSubtitleBoxY(frameHeight, clean.posYPercent, height),
        width = width,
        height = height,
        scale = scale,
    )
}

/**
 * 将字幕样式配置与双语文本渲染为精确坐标定位的 ASS v4+ 脚本，供 FFmpeg 硬压制烧录使用。
 */
internal fun formatStyledSubtitleAss(
    cues: List<SubtitleCue>,
    width: Int,
    height: Int,
    style: SubtitleStyleConfig,
): String {
    val clean = style.sanitized()
    val safeWidth = width.coerceAtLeast(2)
    val safeHeight = height.coerceAtLeast(2)
    val scale = safeWidth / SUBTITLE_REFERENCE_WIDTH
    val primaryFontSize = (clean.fontSizeSp * scale).roundToInt().coerceAtLeast(12)
    val secondaryFontSize = (primaryFontSize * 0.86f).roundToInt().coerceAtLeast(10)

    val primaryRgb = (clean.textColorArgb and 0xFFFFFFL).toInt()
    val primaryAssColor = DanmakuExport.assInlineColor(primaryRgb)
    val secondaryAssColor = DanmakuExport.assInlineColor(0xFFE082)
    val bgAlpha = 255 - (clean.bgOpacityPercent * 255 / 100)
    val backColor = "&H%02X000000&".format(Locale.ROOT, bgAlpha.coerceIn(0, 255))
    val borderStyle = if (clean.bgOpacityPercent > 0) 3 else 1
    val outlineWidth = if (clean.bgOpacityPercent > 0) (3f * scale).roundToInt().coerceAtLeast(2)
    else if (clean.hasShadow) 2 else 0
    val shadowDepth = if (clean.hasShadow) 1 else 0

    // ASS alignment (numpad): 1=bottom-left, 2=bottom-center, 3=bottom-right, 4=mid-left, 5=mid-center, 6=mid-right
    val an = when {
        clean.posXPercent != null -> 5
        clean.alignMode == SubtitleAlign.LEFT -> 4
        clean.alignMode == SubtitleAlign.RIGHT -> 6
        else -> 5
    }
    val customPosX = clean.posXPercent
    val xRatio = when {
        customPosX != null -> customPosX / 100f
        clean.alignMode == SubtitleAlign.LEFT -> 0.05f
        clean.alignMode == SubtitleAlign.RIGHT -> 0.95f
        else -> 0.5f
    }
    val posX = (safeWidth * xRatio).coerceIn(0f, safeWidth.toFloat())
    val posY = (safeHeight * (clean.posYPercent / 100f)).coerceIn(0f, safeHeight.toFloat())

    val out = StringBuilder(1024 + cues.size * 96)
    out.append("[Script Info]\n")
    out.append("; 由「").append(AppIdentity.NAME).append("」生成的自定义样式字幕\n")
    out.append("ScriptType: v4.00+\n")
    out.append("Collisions: Normal\n")
    out.append("PlayResX: ").append(safeWidth).append('\n')
    out.append("PlayResY: ").append(safeHeight).append('\n')
    out.append("WrapStyle: 1\n")
    out.append("ScaledBorderAndShadow: yes\n\n")

    out.append("[V4+ Styles]\n")
    out.append(
        "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, " +
            "BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, " +
            "BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n",
    )
    out.append("Style: Subtitle,Microsoft YaHei,").append(primaryFontSize)
        .append(',').append(primaryAssColor)
        .append(',').append(primaryAssColor)
        .append(',').append(if (clean.bgOpacityPercent > 0) backColor else "&H00000000&")
        .append(',').append(backColor)
        .append(",1,0,0,0,100,100,0,0,")
        .append(borderStyle).append(',').append(outlineWidth).append(',').append(shadowDepth)
        .append(',').append(an).append(",16,16,12,1\n\n")

    out.append("[Events]\n")
    out.append("Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n")

    cues.filter { it.endMillis > it.startMillis && (it.source.isNotBlank() || it.translation.isNotBlank()) }
        .sortedBy { it.startMillis }
        .forEach { cue ->
            val src = DanmakuExport.escapeAss(cue.source.trim())
            val tr = DanmakuExport.escapeAss(cue.translation.trim())
            val textBody = buildString {
                append("{\\an").append(an)
                    .append("\\pos(").append("%.1f".format(Locale.ROOT, posX))
                    .append(',').append("%.1f".format(Locale.ROOT, posY)).append(")}")
                if (src.isNotEmpty() && tr.isNotEmpty()) {
                    append(src).append("\\N{\\fs").append(secondaryFontSize)
                        .append("\\b0\\c").append(secondaryAssColor).append('}').append(tr)
                } else if (src.isNotEmpty()) {
                    append(src)
                } else {
                    append(tr)
                }
            }
            out.append("Dialogue: 3,")
                .append(DanmakuExport.assTime(cue.startMillis)).append(',')
                .append(DanmakuExport.assTime(cue.endMillis))
                .append(",Subtitle,,0,0,0,,")
                .append(textBody).append('\n')
        }
    return out.toString()
}
