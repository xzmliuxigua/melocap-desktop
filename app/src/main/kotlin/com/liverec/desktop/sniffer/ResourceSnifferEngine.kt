package com.liverec.desktop.sniffer

object ResourceSnifferEngine {

    fun isValidUrl(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)
    }

    fun inferFormat(url: String, contentType: String?): String {
        val cType = contentType.orEmpty()
        return when {
            url.contains(".m3u8", ignoreCase = true) || cType.contains("mpegurl", ignoreCase = true) -> "HLS / M3U8 流媒体"
            url.contains(".flv", ignoreCase = true) || cType.contains("flv", ignoreCase = true) -> "HTTP-FLV 流媒体"
            url.contains(".mp4", ignoreCase = true) || cType.contains("mp4", ignoreCase = true) -> "MP4 视频文件"
            else -> "未知网络媒体流"
        }
    }

    fun formatProbeSummary(
        url: String,
        statusCode: Int,
        contentType: String?,
        contentLength: Long,
    ): Pair<Boolean, String> {
        if (statusCode !in 200..299) {
            return false to "探测失败：服务器返回 HTTP $statusCode（流链接可能已过期、需鉴权或禁止访问）"
        }
        val format = inferFormat(url, contentType)
        val sizeText = if (contentLength > 0) "${contentLength / 1024} KB" else "直播持续流"
        return true to "探测成功：$format · 容量/状态：$sizeText (HTTP $statusCode)"
    }

    fun buildFfmpegArgs(targetUrl: String, outputPath: String): List<String> = listOf(
        "-nostdin",
        "-y",
        "-i", targetUrl,
        "-c", "copy",
        "-movflags", "+faststart",
        "-f", "mp4",
        outputPath,
    )

    /** 交互停止用参数：省略 `-nostdin` 以便通过向 stdin 写 `"q\n"` 让 FFmpeg 正常写入 MP4 moov 头。 */
    fun buildInteractiveFfmpegArgs(targetUrl: String, outputPath: String): List<String> = listOf(
        "-y",
        "-i", targetUrl,
        "-c", "copy",
        "-movflags", "+faststart",
        "-f", "mp4",
        outputPath,
    )
}
