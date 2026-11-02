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

    fun buildFfmpegArgs(targetUrl: String, outputPath: String): List<String> = listOf(
        "-nostdin",
        "-y",
        "-i", targetUrl,
        "-c", "copy",
        "-movflags", "+faststart",
        "-f", "mp4",
        outputPath,
    )
}
