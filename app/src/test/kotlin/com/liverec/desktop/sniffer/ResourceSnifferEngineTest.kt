package com.liverec.desktop.sniffer

import org.junit.Assert.*
import org.junit.Test

class ResourceSnifferEngineTest {

    @Test
    fun `isValidUrl verifies http and https protocols`() {
        assertTrue(ResourceSnifferEngine.isValidUrl("http://example.com/live.flv"))
        assertTrue(ResourceSnifferEngine.isValidUrl("https://example.com/playlist.m3u8?token=123"))
        assertFalse(ResourceSnifferEngine.isValidUrl("ftp://example.com/video.mp4"))
        assertFalse(ResourceSnifferEngine.isValidUrl("rtmp://example.com/live/stream"))
        assertFalse(ResourceSnifferEngine.isValidUrl("   "))
    }

    @Test
    fun `inferFormat detects HLS FLV and MP4 formats`() {
        assertEquals("HLS / M3U8 流媒体", ResourceSnifferEngine.inferFormat("https://cdn.com/live.m3u8", null))
        assertEquals("HLS / M3U8 流媒体", ResourceSnifferEngine.inferFormat("https://cdn.com/stream", "application/vnd.apple.mpegurl"))
        assertEquals("HTTP-FLV 流媒体", ResourceSnifferEngine.inferFormat("https://cdn.com/live.flv?sign=abc", null))
        assertEquals("HTTP-FLV 流媒体", ResourceSnifferEngine.inferFormat("https://cdn.com/stream", "video/x-flv"))
        assertEquals("MP4 视频文件", ResourceSnifferEngine.inferFormat("https://cdn.com/video.mp4", null))
        assertEquals("MP4 视频文件", ResourceSnifferEngine.inferFormat("https://cdn.com/file", "video/mp4"))
        assertEquals("未知网络媒体流", ResourceSnifferEngine.inferFormat("https://cdn.com/unknown", "application/octet-stream"))
    }

    @Test
    fun `buildFfmpegArgs contains safe faststart and copy options without broken adts filters`() {
        val args = ResourceSnifferEngine.buildFfmpegArgs(
            targetUrl = "https://cdn.com/live.m3u8",
            outputPath = "E:/output.mp4",
        )
        assertTrue(args.contains("-y"))
        assertTrue(args.contains("-nostdin"))
        assertTrue(args.contains("-i"))
        assertTrue(args.contains("https://cdn.com/live.m3u8"))
        assertTrue(args.contains("-c"))
        assertTrue(args.contains("copy"))
        assertTrue(args.contains("-movflags"))
        assertTrue(args.contains("+faststart"))
        assertTrue(args.contains("-f"))
        assertTrue(args.contains("mp4"))
        assertEquals("E:/output.mp4", args.last())
        // Crucial: Must NOT contain hardcoded -bsf:a aac_adtstoasc which crashes on non-AAC/MP3/Opus streams
        assertFalse(args.contains("aac_adtstoasc"))
    }
}
