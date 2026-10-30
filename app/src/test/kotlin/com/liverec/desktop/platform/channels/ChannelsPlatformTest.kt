package com.liverec.desktop.platform.channels

import com.liverec.desktop.platform.StreamFormat
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ChannelsPlatformTest {

    private val platform = ChannelsPlatform()

    @Test
    fun `normalizeRoomId validates URL format and creates reversible roomId`() = runBlocking {
        val rawUrl = "https://finder.video.qq.com/live/stream123.flv?auth_key=abcd987"
        val roomId = platform.normalizeRoomId(rawUrl)
        assertNotNull("URL must be accepted", roomId)

        // 验证解码回原始 URL
        val decoded = ChannelsPlatform.roomIdToUrl(roomId!!)
        assertEquals(rawUrl, decoded)

        // 非法输入应当拒绝
        assertNull(platform.normalizeRoomId("not_a_valid_url"))
        assertNull(platform.normalizeRoomId("ftp://invalid.com/stream"))
        assertNull(platform.normalizeRoomId(""))
    }

    @Test
    fun `resolveStream produces correct stream format for FLV and M3U8`() = runBlocking {
        val flvUrl = "https://finder.video.qq.com/live/test.flv?key=1"
        val flvRoomId = ChannelsPlatform.urlToRoomId(flvUrl)
        val flvInfo = platform.resolveStream(flvRoomId)
        assertEquals(StreamFormat.FLV, flvInfo.format)
        assertEquals(flvUrl, flvInfo.url)

        val m3u8Url = "https://finder.video.qq.com/live/test.m3u8?key=2"
        val m3u8RoomId = ChannelsPlatform.urlToRoomId(m3u8Url)
        val m3u8Info = platform.resolveStream(m3u8RoomId)
        assertEquals(StreamFormat.TS, m3u8Info.format)
        assertEquals(m3u8Url, m3u8Info.url)
    }
}
