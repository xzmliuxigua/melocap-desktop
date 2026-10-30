package com.liverec.desktop.platform.xiaohongshu

import org.junit.Assert.*
import org.junit.Test

class XiaohongshuParseTest {

    @Test
    fun `extractXhsRoomId handles various URL formats`() {
        // 1. 标准网页直播间链接
        val url1 = "https://www.xiaohongshu.com/hina/livestream/65b1234abcd?share_source=liveRoom"
        assertEquals("65b1234abcd", extractXhsRoomId(url1))

        // 2. redelight 域名
        val url2 = "https://www.redelight.cn/hina/livestream/66c9876efgh?host_id=123"
        assertEquals("66c9876efgh", extractXhsRoomId(url2))

        // 3. 带 query 参数的 room_id
        val url3 = "https://www.xiaohongshu.com/live?room_id=room_xyz_999&source=share"
        assertEquals("room_xyz_999", extractXhsRoomId(url3))

        // 4. 纯房间 ID
        assertEquals("65b1234abcd", extractXhsRoomId("65b1234abcd"))

        // 5. 短链识别
        assertTrue(isXhsShortLink("http://xhslink.com/a/X8k9Y2"))
        assertTrue(isXhsShortLink("https://xhslink.com/m/Z1a2B3"))
        assertFalse(isXhsShortLink("https://live.bilibili.com/123"))
    }

    @Test
    fun `parseXhsStreamInfo extracts stream url and metadata from share_info JSON`() {
        val sampleJson = """
            {
                "code": 0,
                "success": true,
                "msg": "成功",
                "data": {
                    "live_status": 1,
                    "title": "春季好物直播专场",
                    "host_info": {
                        "nickname": "时尚达人小红",
                        "userid": "user_778899"
                    },
                    "media_url": "https://live-source-play-hw.xhscdn.com/live/stream_xhs_12345.flv?sign=abcdef",
                    "hls_url": "https://live-source-play-hw.xhscdn.com/live/stream_xhs_12345.m3u8"
                }
            }
        """.trimIndent()

        val info = parseXhsStreamInfo(sampleJson, "65b1234abcd")
        assertNotNull(info)
        assertEquals("https://live-source-play-hw.xhscdn.com/live/stream_xhs_12345.flv?sign=abcdef", info?.url)
        assertEquals("时尚达人小红", info?.anchorName)
        assertEquals("春季好物直播专场", info?.roomTitle)
    }

    @Test
    fun `parseXhsStreamInfo returns null when offline`() {
        val offlineJson = """
            {
                "code": 0,
                "success": true,
                "data": {
                    "live_status": 0,
                    "title": "已下播"
                }
            }
        """.trimIndent()

        val info = parseXhsStreamInfo(offlineJson, "65b1234abcd")
        assertNull("Offline stream info should be null", info)
    }
}
