package com.liverec.desktop.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 自定义文件命名模板引擎（支持录播场次目录名与导出作品文件名）。
 *
 * 设计边界：
 * - 仅定制「录播场次文件夹名」（如 `20261226_213045`）与「导出作品文件名」（切片 / 剪辑成片）；
 * - 场次内部协议文件（`seg_000.flv`、`session.mp4`、`session.json`、`danmaku.ass` 等）保持固定不变，
 *   确保媒体库、播放器、转封装、字幕与剪辑器全链路零回归；
 * - 严格禁止 `/`、`\`、`..` 及 Windows 非法字符与保留设备名，杜绝目录穿越与落盘失败。
 */
object FileNamingTemplate {

    const val DEFAULT_SESSION_DIR_TEMPLATE = "{日期}_{时间}"
    const val DEFAULT_EXPORT_FILE_TEMPLATE = "{日期}_{时间}_{名称}"

    const val MAX_TEMPLATE_LENGTH = 120
    const val MAX_SESSION_DIR_LENGTH = 96
    const val MAX_EXPORT_STEM_LENGTH = 120

    data class TokenSpec(
        val zhToken: String,
        val enToken: String,
        val labelKey: String,
    )

    val SESSION_DIR_TOKENS: List<TokenSpec> = listOf(
        TokenSpec("{日期}", "{date}", "日期"),
        TokenSpec("{时间}", "{time}", "时间"),
        TokenSpec("{主播名}", "{anchor}", "主播名"),
        TokenSpec("{房间号}", "{room}", "房间号"),
        TokenSpec("{标题}", "{title}", "标题"),
        TokenSpec("{平台}", "{platform}", "平台"),
        TokenSpec("{画质}", "{quality}", "画质"),
    )

    val EXPORT_FILE_TOKENS: List<TokenSpec> = listOf(
        TokenSpec("{日期}", "{date}", "日期"),
        TokenSpec("{时间}", "{time}", "时间"),
        TokenSpec("{名称}", "{name}", "名称"),
        TokenSpec("{主播名}", "{anchor}", "主播名"),
        TokenSpec("{房间号}", "{room}", "房间号"),
        TokenSpec("{标题}", "{title}", "标题"),
        TokenSpec("{平台}", "{platform}", "平台"),
    )

    private val WHITESPACE_CTRL = Regex("""[\r\n\t]+""")
    private val ILLEGAL_FILENAME_CHARS = Regex("""[\\/:*?"<>|\u0000-\u001F]""")
    private val MULTI_DOTS = Regex("""\.{2,}""")
    private val MULTI_UNDERSCORES = Regex("""_{2,}""")
    private val MULTI_HYPHENS = Regex("""-{2,}""")
    private val MULTI_SPACES = Regex(""" {2,}""")
    private val MIXED_DASH_UNDERSCORE = Regex("""_\s*-|-\s*_""")
    private val SPACE_UNDERSCORE = Regex("""\s+_|_\s+""")
    private val RESERVED_WINDOWS_NAMES = setOf(
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
    )

    private val TOKEN_PATTERN = Regex("""\{([^{}]+)\}""")

    fun sanitizeTemplate(raw: String?, defaultTemplate: String): String {
        val cleaned = raw.orEmpty()
            .replace(WHITESPACE_CTRL, " ")
            .replace('/', '_')
            .replace('\\', '_')
            .trim()
        val truncated = truncateUtf16Safe(cleaned, MAX_TEMPLATE_LENGTH).trim()
        return truncated.ifEmpty { defaultTemplate }
    }

    fun usesTitleToken(template: String?): Boolean {
        val raw = template.orEmpty()
        return raw.contains("{标题}") || raw.contains("{title}", ignoreCase = true)
    }

    fun renderSessionDirName(
        template: String?,
        anchorName: String? = null,
        roomId: String? = null,
        title: String? = null,
        platformName: String? = null,
        qualityLabel: String? = null,
        atMillis: Long = System.currentTimeMillis(),
        zone: TimeZone = TimeZone.getDefault(),
    ): String {
        val dateText = formatDate(atMillis, zone)
        val timeText = formatTime(atMillis, zone)
        val fallback = "${dateText}_$timeText"
        val effectiveTemplate = sanitizeTemplate(template, DEFAULT_SESSION_DIR_TEMPLATE)
        val values = mapOf(
            "日期" to dateText,
            "date" to dateText,
            "时间" to timeText,
            "time" to timeText,
            "主播名" to sanitizeTokenValue(anchorName),
            "anchor" to sanitizeTokenValue(anchorName),
            "房间号" to sanitizeTokenValue(roomId),
            "room" to sanitizeTokenValue(roomId),
            "标题" to sanitizeTokenValue(title),
            "title" to sanitizeTokenValue(title),
            "平台" to sanitizeTokenValue(platformName),
            "platform" to sanitizeTokenValue(platformName),
            "画质" to sanitizeTokenValue(qualityLabel),
            "quality" to sanitizeTokenValue(qualityLabel),
            "名称" to sanitizeTokenValue(anchorName ?: roomId),
            "name" to sanitizeTokenValue(anchorName ?: roomId),
        )
        return renderAndSanitize(
            template = effectiveTemplate,
            values = values,
            maxLength = MAX_SESSION_DIR_LENGTH,
            fallback = fallback,
        )
    }

    fun renderExportFileName(
        template: String?,
        name: String? = null,
        anchorName: String? = null,
        roomId: String? = null,
        title: String? = null,
        platformName: String? = null,
        qualityLabel: String? = null,
        atMillis: Long = System.currentTimeMillis(),
        zone: TimeZone = TimeZone.getDefault(),
    ): String {
        val dateText = formatDate(atMillis, zone)
        val timeText = formatTime(atMillis, zone)
        val effectiveName = sanitizeTokenValue(name)
        val effectiveAnchor = sanitizeTokenValue(anchorName?.takeIf { it.isNotBlank() } ?: name)
        val fallback = if (effectiveName.isNotEmpty()) "${dateText}_${timeText}_$effectiveName" else "${dateText}_$timeText"
        val effectiveTemplate = sanitizeTemplate(template, DEFAULT_EXPORT_FILE_TEMPLATE)
        val values = mapOf(
            "日期" to dateText,
            "date" to dateText,
            "时间" to timeText,
            "time" to timeText,
            "名称" to effectiveName,
            "name" to effectiveName,
            "主播名" to effectiveAnchor,
            "anchor" to effectiveAnchor,
            "房间号" to sanitizeTokenValue(roomId),
            "room" to sanitizeTokenValue(roomId),
            "标题" to sanitizeTokenValue(title),
            "title" to sanitizeTokenValue(title),
            "平台" to sanitizeTokenValue(platformName),
            "platform" to sanitizeTokenValue(platformName),
            "画质" to sanitizeTokenValue(qualityLabel),
            "quality" to sanitizeTokenValue(qualityLabel),
        )
        return renderAndSanitize(
            template = effectiveTemplate,
            values = values,
            maxLength = MAX_EXPORT_STEM_LENGTH,
            fallback = fallback,
        )
    }

    private fun renderAndSanitize(
        template: String,
        values: Map<String, String>,
        maxLength: Int,
        fallback: String,
    ): String {
        val substituted = TOKEN_PATTERN.replace(template) { match ->
            val key = match.groupValues[1].trim()
            values[key] ?: values[key.lowercase(Locale.ROOT)] ?: match.value
        }
        val cleaned = sanitizeFinalSegment(substituted, maxLength)
        return cleaned.ifEmpty { sanitizeFinalSegment(fallback, maxLength).ifEmpty { "recording" } }
    }

    internal fun sanitizeTokenValue(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.trim()
            .replace(ILLEGAL_FILENAME_CHARS, "_")
            .replace(MULTI_DOTS, "_")
            .replace(MULTI_SPACES, " ")
            .replace(MULTI_UNDERSCORES, "_")
            .trim(' ', '.', '_', '-')
    }

    internal fun sanitizeFinalSegment(raw: String, maxLength: Int): String {
        var text = raw
            .replace(ILLEGAL_FILENAME_CHARS, "_")
            .replace(MULTI_DOTS, "_")
            .replace(MULTI_SPACES, " ")
            .replace(MULTI_UNDERSCORES, "_")
            .replace(MULTI_HYPHENS, "-")

        // 清理空占位符两侧残留的连续混合分隔符（如 "20261226__-_" -> "20261226_"）
        text = text.replace(MIXED_DASH_UNDERSCORE, "_")
            .replace(SPACE_UNDERSCORE, "_")
            .replace(MULTI_UNDERSCORES, "_")
            .replace(MULTI_HYPHENS, "-")
            .replace(MULTI_SPACES, " ")
            .trim(' ', '.', '_', '-')

        if (text.length > maxLength) {
            text = truncateUtf16Safe(text, maxLength).trim(' ', '.', '_', '-')
        }
        if (text.isEmpty()) return ""

        val stemBeforeDot = text.substringBefore('.').trimEnd(' ').uppercase(Locale.ROOT)
        if (stemBeforeDot in RESERVED_WINDOWS_NAMES) {
            text = truncateUtf16Safe("_$text", maxLength).trimEnd(' ', '.')
        }
        return text
    }

    private fun truncateUtf16Safe(text: String, maxLength: Int): String {
        if (text.length <= maxLength) return text
        if (maxLength <= 0) return ""
        val cut = if (Character.isHighSurrogate(text[maxLength - 1])) maxLength - 1 else maxLength
        return text.substring(0, cut)
    }

    private fun formatDate(atMillis: Long, zone: TimeZone): String =
        SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = zone }.format(Date(atMillis))

    private fun formatTime(atMillis: Long, zone: TimeZone): String =
        SimpleDateFormat("HHmmss", Locale.US).apply { timeZone = zone }.format(Date(atMillis))
}
