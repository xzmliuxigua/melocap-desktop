package com.liverec.desktop.editing

import com.liverec.desktop.danmaku.DanmakuExport
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

const val MIN_OVERLAY_MILLIS = 300L
const val MAX_OVERLAY_MILLIS = 60L * 60L * 1000L
const val DEFAULT_TEXT_OVERLAY_MILLIS = 3_000L
const val DEFAULT_PIP_OVERLAY_MILLIS = 4_000L
const val MAX_MARKER_LABEL_LEN = 40

/** 时间线手动标记（标尺旗帜，支持跳转与重命名/删除）。 */
data class ClipMarker(
    val id: String = UUID.randomUUID().toString(),
    val atMillis: Long,
    val label: String = "",
    val anchorSegmentId: String? = null,
    val anchorOffsetMillis: Long = 0L,
)

/** 独立自由文字 / 标题 / 水印叠加层（与自动字幕完全分离）。 */
data class ClipTextOverlay(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val startAtMillis: Long = 0L,
    val durationMillis: Long = DEFAULT_TEXT_OVERLAY_MILLIS,
    val posX: Float = 0.5f,
    val posY: Float = 0.16f,
    val fontSize: Int = 42,
    val colorHex: String = "#FFFFFF",
    val bgAlpha: Float = 0.35f,
    val disabled: Boolean = false,
    val anchorSegmentId: String? = null,
    val anchorOffsetMillis: Long = 0L,
    val presetId: String = FancyTextPreset.CLASSIC.id,
    val scale: Float = 1f,
    val rotationDeg: Float = 0f,
    val opacity: Float = 1f,
    val keyframes: ClipKeyframes = ClipKeyframes.EMPTY,
) {
    val endAtMillis: Long get() = startAtMillis + durationMillis
}

/** 独立画中画 / 图片 / 贴纸 / 水印叠加层（支持归一化坐标、缩放、旋转与关键帧）。 */
data class ClipPipOverlay(
    val id: String = UUID.randomUUID().toString(),
    val source: ClipSource,
    val startAtMillis: Long = 0L,
    val durationMillis: Long = DEFAULT_PIP_OVERLAY_MILLIS,
    val posX: Float = 0.82f,
    val posY: Float = 0.2f,
    val scale: Float = 0.28f,
    val opacity: Float = 1f,
    val disabled: Boolean = false,
    val anchorSegmentId: String? = null,
    val anchorOffsetMillis: Long = 0L,
    val rotationDeg: Float = 0f,
    val keyframes: ClipKeyframes = ClipKeyframes.EMPTY,
) {
    val endAtMillis: Long get() = startAtMillis + durationMillis
}

fun sanitizeColorHex(raw: String?): String {
    val cleaned = raw?.trim()?.removePrefix("#").orEmpty()
    return if (cleaned.length == 6 && cleaned.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
        "#${cleaned.uppercase(Locale.ROOT)}"
    } else {
        "#FFFFFF"
    }
}

fun sanitizeClipMarker(marker: ClipMarker): ClipMarker {
    val id = marker.id.ifBlank { UUID.randomUUID().toString() }
    return ClipMarker(
        id = id,
        atMillis = marker.atMillis.coerceAtLeast(0L),
        label = marker.label.replace('\n', ' ').replace('\r', ' ').trim().take(MAX_MARKER_LABEL_LEN),
        anchorSegmentId = marker.anchorSegmentId?.trim()?.takeIf { it.isNotEmpty() },
        anchorOffsetMillis = if (marker.anchorSegmentId.isNullOrBlank()) 0L else marker.anchorOffsetMillis.coerceAtLeast(0L),
    )
}

fun sanitizeClipTextOverlay(overlay: ClipTextOverlay): ClipTextOverlay? {
    val text = overlay.text.trimEnd('\r')
    if (text.isBlank()) return null
    val id = overlay.id.ifBlank { UUID.randomUUID().toString() }
    val safeDur = overlay.durationMillis.coerceIn(MIN_OVERLAY_MILLIS, MAX_OVERLAY_MILLIS)
    return ClipTextOverlay(
        id = id,
        text = text.take(200),
        startAtMillis = overlay.startAtMillis.coerceAtLeast(0L),
        durationMillis = safeDur,
        posX = if (overlay.posX.isFinite()) overlay.posX.coerceIn(0.05f, 0.95f) else 0.5f,
        posY = if (overlay.posY.isFinite()) overlay.posY.coerceIn(0.05f, 0.95f) else 0.16f,
        fontSize = overlay.fontSize.coerceIn(16, 120),
        colorHex = sanitizeColorHex(overlay.colorHex),
        bgAlpha = if (overlay.bgAlpha.isFinite()) overlay.bgAlpha.coerceIn(0f, 1f) else 0.35f,
        disabled = overlay.disabled,
        anchorSegmentId = overlay.anchorSegmentId?.trim()?.takeIf { it.isNotEmpty() },
        anchorOffsetMillis = if (overlay.anchorSegmentId.isNullOrBlank()) 0L else overlay.anchorOffsetMillis.coerceAtLeast(0L),
        presetId = FancyTextPreset.fromId(overlay.presetId).id,
        scale = if (overlay.scale.isFinite()) overlay.scale.coerceIn(0.2f, 4f) else 1f,
        rotationDeg = if (overlay.rotationDeg.isFinite()) overlay.rotationDeg.coerceIn(-360f, 360f) else 0f,
        opacity = if (overlay.opacity.isFinite()) overlay.opacity.coerceIn(0f, 1f) else 1f,
        keyframes = overlay.keyframes.sanitized(safeDur),
    )
}

fun sanitizeClipPipOverlay(overlay: ClipPipOverlay): ClipPipOverlay? {
    val ref = overlay.source.ref.trim()
    if (ref.isEmpty()) return null
    val id = overlay.id.ifBlank { UUID.randomUUID().toString() }
    val safeDur = overlay.durationMillis.coerceIn(MIN_OVERLAY_MILLIS, MAX_OVERLAY_MILLIS)
    return ClipPipOverlay(
        id = id,
        source = ClipSource(overlay.source.kind, ref),
        startAtMillis = overlay.startAtMillis.coerceAtLeast(0L),
        durationMillis = safeDur,
        posX = if (overlay.posX.isFinite()) overlay.posX.coerceIn(0.05f, 0.95f) else 0.82f,
        posY = if (overlay.posY.isFinite()) overlay.posY.coerceIn(0.05f, 0.95f) else 0.2f,
        scale = if (overlay.scale.isFinite()) overlay.scale.coerceIn(0.05f, 1.5f) else 0.28f,
        opacity = if (overlay.opacity.isFinite()) overlay.opacity.coerceIn(0f, 1f) else 1f,
        disabled = overlay.disabled,
        anchorSegmentId = overlay.anchorSegmentId?.trim()?.takeIf { it.isNotEmpty() },
        anchorOffsetMillis = if (overlay.anchorSegmentId.isNullOrBlank()) 0L else overlay.anchorOffsetMillis.coerceAtLeast(0L),
        rotationDeg = if (overlay.rotationDeg.isFinite()) overlay.rotationDeg.coerceIn(-360f, 360f) else 0f,
        keyframes = overlay.keyframes.sanitized(safeDur),
    )
}

/** 将 `#RRGGBB` 转为 ASS 颜色值 `&HBBGGRR&`（不含 alpha，专供 `\1c`/`\3c`/`\4c` 内联覆盖）。 */
private fun hexToAssBgrTag(hex: String): String {
    val clean = sanitizeColorHex(hex).removePrefix("#")
    val rr = clean.substring(0, 2)
    val gg = clean.substring(2, 4)
    val bb = clean.substring(4, 6)
    return "&H$bb$gg$rr&"
}

/** 将 `#RRGGBB` 与不透明度转为 ASS 样式字段 `&HAABBGGRR`（专供 `Style:` 行）。 */
private fun hexToAssStyleColor(hex: String, alpha01: Float): String {
    val clean = sanitizeColorHex(hex).removePrefix("#")
    val rr = clean.substring(0, 2)
    val gg = clean.substring(2, 4)
    val bb = clean.substring(4, 6)
    val aa = ((1f - alpha01.coerceIn(0f, 1f)) * 255f).roundToInt().coerceIn(0, 255)
    return String.format(Locale.ROOT, "&H%02X%s%s%s", aa, bb, gg, rr)
}

private fun formatAssTimestamp(millis: Long): String {
    val safe = millis.coerceAtLeast(0L)
    val h = safe / 3_600_000L
    val m = (safe % 3_600_000L) / 60_000L
    val s = (safe % 60_000L) / 1_000L
    val cs = (safe % 1_000L) / 10L
    return String.format(Locale.ROOT, "%d:%02d:%02d.%02d", h, m, s, cs)
}

/** 逐行转义并保留显式换行符为 ASS `\N`。 */
private fun escapeAssMultiline(text: String): String =
    text.replace("\r\n", "\n").replace('\r', '\n')
        .split('\n')
        .joinToString("\\N") { DanmakuExport.escapeAss(it) }

/** 生成自由文字 / 水印层的 ASS 字幕文件（绕过 Windows drawtext 字体路径转义坑）。 */
fun formatTextOverlaysAss(
    overlays: List<ClipTextOverlay>,
    canvasWidth: Int,
    canvasHeight: Int,
    filmMillis: Long,
): String {
    val active = overlays.mapNotNull(::sanitizeClipTextOverlay).filter {
        !it.disabled && it.startAtMillis < filmMillis
    }
    val w = canvasWidth.coerceAtLeast(2)
    val h = canvasHeight.coerceAtLeast(2)
    val sb = StringBuilder(512)
    sb.appendLine("[Script Info]")
    sb.appendLine("ScriptType: v4.00+")
    sb.appendLine("WrapStyle: 2")
    sb.appendLine("PlayResX: $w")
    sb.appendLine("PlayResY: $h")
    sb.appendLine("ScaledBorderAndShadow: yes")
    sb.appendLine()
    sb.appendLine("[V4+ Styles]")
    sb.appendLine("Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding")
    // BorderStyle=1：无底色描边字（绝不可用 BorderStyle=3，否则 libass 必画实心方盒）。
    sb.appendLine("Style: FreeText,Microsoft YaHei UI,42,&H00FFFFFF,&H00FFFFFF,&H00000000,&H00000000,1,0,0,0,100,100,0,0,1,2.5,0,5,0,0,0,1")
    sb.appendLine()
    sb.appendLine("[Events]")
    sb.appendLine("Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text")

    val scaleFactor = h / 1080f
    for ((idx, item) in active.withIndex()) {
        val startMs = item.startAtMillis
        val endMs = minOf(item.endAtMillis, filmMillis)
        if (endMs <= startMs) continue
        val xPx = (item.posX * w).roundToInt()
        val yPx = (item.posY * h).roundToInt()
        val fs = (item.fontSize * scaleFactor).roundToInt().coerceIn(12, 240)
        val hasBg = item.bgAlpha > 0.02f
        val primaryStyle = hexToAssStyleColor(item.colorHex, 1f)
        val primaryTag = hexToAssBgrTag(item.colorHex)
        val escapedText = escapeAssMultiline(item.text)
        if (!hasBg) {
            val outlineW = (2.5f * scaleFactor).coerceAtLeast(1f)
            sb.append("Dialogue: ${10 + idx},${formatAssTimestamp(startMs)},${formatAssTimestamp(endMs)},FreeText,,0,0,0,,")
            sb.appendLine("{\\an5\\pos($xPx,$yPx)\\fs$fs\\1c$primaryTag\\3c&H000000&\\3a&H40&\\bord${String.format(Locale.ROOT, "%.1f", outlineW)}\\shad0}$escapedText")
        } else {
            val outlineW = (6f * scaleFactor).coerceAtLeast(2f)
            val bgStyleCol = hexToAssStyleColor("#000000", item.bgAlpha)
            val bgAlphaInt = ((1f - item.bgAlpha.coerceIn(0f, 1f)) * 255f).roundToInt().coerceIn(0, 255)
            val bgAlphaTag = String.format(Locale.ROOT, "&H%02X&", bgAlphaInt)
            val styleName = "FreeTextBg$idx"
            val styleLine = "Style: $styleName,Microsoft YaHei UI,$fs,$primaryStyle,&H00FFFFFF,$bgStyleCol,$bgStyleCol,1,0,0,0,100,100,0,0,3,${String.format(Locale.ROOT, "%.1f", outlineW)},0,5,0,0,0,1"
            val insertAt = sb.indexOf("\n[Events]")
            if (insertAt >= 0) sb.insert(insertAt, "\n$styleLine")
            sb.append("Dialogue: ${10 + idx},${formatAssTimestamp(startMs)},${formatAssTimestamp(endMs)},$styleName,,0,0,0,,")
            sb.appendLine("{\\an5\\pos($xPx,$yPx)\\fs$fs\\1c$primaryTag\\3c&H000000&\\3a$bgAlphaTag\\bord${String.format(Locale.ROOT, "%.1f", outlineW)}\\shad0}$escapedText")
        }
    }
    return sb.toString()
}
