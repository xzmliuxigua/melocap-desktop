package com.liverec.desktop.platform.xiaohongshu

import com.liverec.desktop.platform.StreamFormat
import org.junit.Assert.*
import org.junit.Test

/**
 * 小红书解析测试。
 *
 * 注意：这些用例里的 JSON 结构都是 **2026-10-31 从真实直播间页面抓下来的**，
 * 不是凭空猜的格式。之前那版测试用的是一个根本不存在的
 * `share_info` 接口格式，所以测试全绿但实际上线一直失败。
 */
class XiaohongshuParseTest {

    // ──── 短链与 roomId 提取 ────

    @Test
    fun `识别 xhslink 短链`() {
        assertTrue(isXhsShortLink("http://xhslink.com/a/X8k9Y2"))
        assertTrue(isXhsShortLink("https://xhslink.com/m/Z1a2B3"))
        assertTrue(isXhsShortLink("https://xhslink.com/o/91aoAPvrGdC"))
        assertFalse(isXhsShortLink("https://live.bilibili.com/123"))
    }

    @Test
    fun `从带 shareId 的真实落地页取最后一段作为 roomId`() {
        // 这是短链真实重定向后的形状：/livestream/{shareId}/{roomId}
        val url = "https://www.xiaohongshu.com/livestream/dynpathW7tY1pks/570521202845697753" +
            "?timestamp=1793459653896&source=share_out_of_app" +
            "&xsec_token=UBEMu96J1DJ4yKzD6DzMfeMVeKqVP&xsec_source=app_share"
        assertEquals("570521202845697753", extractXhsRoomId(url))
    }

    @Test
    fun `从单段路径取 roomId`() {
        assertEquals(
            "65b1234abcd",
            extractXhsRoomId("https://www.xiaohongshu.com/livestream/65b1234abcd"),
        )
    }

    @Test
    fun `从 query 参数取 roomId`() {
        assertEquals(
            "room_xyz_999",
            extractXhsRoomId("https://www.xiaohongshu.com/live?room_id=room_xyz_999&source=share"),
        )
    }

    @Test
    fun `纯 roomId 直接通过`() {
        assertEquals("570521202845697753", extractXhsRoomId("570521202845697753"))
    }

    @Test
    fun `短链不能静态提取 roomId`() {
        // 必须先跟随重定向，这里返回 null 是预期行为。
        assertNull(extractXhsRoomId("https://xhslink.com/o/91aoAPvrGdC"))
    }

    @Test
    fun `不是直播链接的普通网址返回 null`() {
        assertNull(extractXhsRoomId("https://www.xiaohongshu.com/explore/abc123"))
    }

    // ──── 直播中的页面 ────

    /** 真实页面结构（截取自 2026-10-31 实测，只保留相关字段）。 */
    private val livingPage = """
        <!doctype html><html><body>
        <script>window.__SSR__=true</script>
        <script>window.__INITIAL_STATE__={"liveStream":{"pageStatus":"success","liveStatus":"success",
        "errorMessage":"","errorType":"common","roomData":{"hostInfo":{"nickName":"Amandaa"},
        "roomInfo":{"roomId":"570521202845697753","roomTitle":"新来的","status":2,
        "pullConfig":"{\"h265\":[],\"h264\":[{\"master_url\":\"http:\/\/live-source-play.xhscdn.com\/live\/570521202845697753.m3u8\",\"quality_type_name\":\"原画\"},{\"master_url\":\"http:\/\/live-source-play.xhscdn.com\/live\/570521202845697753.flv\",\"quality_type_name\":\"原画\"}],\"width\":1080,\"height\":1920}"}},
        "comments":[],"badgeData":{}}}</script>
        </body></html>
    """.trimIndent()

    @Test
    fun `直播中页面能解析出流地址与主播信息`() {
        val info = parseXhsPageStream(livingPage, "570521202845697753")
        assertNotNull("应该能解析出流", info)
        // 优先选 FLV（录制器原生按 FLV 处理）
        assertEquals("http://live-source-play.xhscdn.com/live/570521202845697753.flv", info!!.url)
        assertEquals(StreamFormat.FLV, info.format)
        assertEquals("Amandaa", info.anchorName)
        assertEquals("新来的", info.roomTitle)
    }

    @Test
    fun `只有 m3u8 时退回 TS 格式`() {
        val page = """<script>window.__INITIAL_STATE__={"liveStream":{"pageStatus":"success",
            "roomData":{"hostInfo":{"nickName":"x"},"roomInfo":{"roomId":"1","roomTitle":"t",
            "pullConfig":"{\"h264\":[{\"master_url\":\"http:\/\/a\/b.m3u8\"}]}"}}}}</script>"""
        val info = parseXhsPageStream(page, "1")
        assertNotNull(info)
        assertEquals(StreamFormat.TS, info!!.format)
    }

    // ──── 未开播的页面 ────

    @Test
    fun `未开播页面 pageStatus 为 error 时返回 null`() {
        // 实测未开播时：pageStatus=error，roomData 缺失
        val offlinePage = """<script>window.__INITIAL_STATE__={"liveStream":
            {"pageStatus":"error","liveStatus":"success",
             "errorMessage":"未找到直播间，请稍后再试","errorType":"common"}}</script>"""
        assertNull(parseXhsPageStream(offlinePage, "123"))
    }

    @Test
    fun `页面里没有 liveStream 时返回 null`() {
        val page = """<script>window.__INITIAL_STATE__={"global":{}}</script>"""
        assertNull(parseXhsPageStream(page, "123"))
    }

    @Test
    fun `没有 __INITIAL_STATE__ 的页面返回 null`() {
        assertNull(parseXhsPageStream("<html><body>hello</body></html>", "123"))
    }

    @Test
    fun `pullConfig 缺失时返回 null`() {
        val page = """<script>window.__INITIAL_STATE__={"liveStream":{"pageStatus":"success",
            "roomData":{"hostInfo":{"nickName":"x"},"roomInfo":{"roomId":"1","roomTitle":"t"}}}}</script>"""
        assertNull(parseXhsPageStream(page, "1"))
    }

    // ──── JS 字面量兼容 ────

    @Test
    fun `对象里的裸 undefined 不会让解析崩掉`() {
        // 真实页面里有 "acceptLanguageFromHeader":undefined 这种写法，
        // JSONObject 直接喂会抛异常。
        val page = """<script>window.__INITIAL_STATE__={"a":undefined,"liveStream":
            {"pageStatus":"error","errorMessage":"x"}}</script>"""
        // 不崩即可；这个页面本身是未开播形态。
        assertNull(parseXhsPageStream(page, "1"))
    }
}
