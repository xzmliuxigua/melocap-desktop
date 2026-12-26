package com.liverec.desktop.platform

import com.liverec.desktop.platform.douyu.DouyuPlatform
import com.liverec.desktop.platform.douyu.DouyuRoomAliasCache
import com.liverec.desktop.platform.douyu.parseDouyuInputRef
import com.liverec.desktop.platform.douyu.parseDouyuRealRoomIdFromHtml
import com.liverec.desktop.platform.douyu.parseRoomIdFromUrl
import com.liverec.desktop.platform.douyu.parseRoomInfo
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DouyuImportAndVanityTest {

    @Before
    fun clearBefore() {
        DouyuRoomAliasCache.clear()
    }

    @After
    fun clearAfter() {
        DouyuRoomAliasCache.clear()
    }

    private fun mockClient(handler: (Request) -> Response): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain -> handler(chain.request()) })
            .build()

    private fun response(
        request: Request,
        code: Int,
        body: String,
        contentType: String = "application/json; charset=utf-8",
    ): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("HTTP $code")
        .body(body.toResponseBody(contentType.toMediaType()))
        .build()

    @Test
    fun `parseDouyuInputRef supports bare IDs, topic rid, beta, mobile share, vanity slugs and share text`() {
        assertEquals("6657", parseDouyuInputRef("6657")?.candidate)
        assertTrue(parseDouyuInputRef("6657")!!.isNumeric)

        assertEquals("288016", parseDouyuInputRef("https://www.douyu.com/topic/S15?rid=288016")?.candidate)
        assertEquals("288016", parseRoomIdFromUrl("https://www.douyu.com/topic/S15?rid=288016&dyshid=0-abc"))
        assertEquals("6657", parseRoomIdFromUrl("https://www.douyu.com/beta/6657"))
        assertEquals("6657", parseRoomIdFromUrl("https://m.douyu.com/room/share/6657?from=app"))
        assertEquals(
            "288016",
            parseDouyuInputRef("【英雄联盟官方赛事】正在斗鱼直播 https://www.douyu.com/topic/S15?rid=288016 快来围观！")?.candidate,
        )
        assertEquals("6657", parseDouyuInputRef("(https://www.douyu.com/6657),")?.candidate)

        val slugRef = parseDouyuInputRef("https://www.douyu.com/yjj")
        assertNotNull(slugRef)
        assertEquals("yjj", slugRef!!.candidate)
        assertFalse(slugRef.isNumeric)

        // 非法路径片段白名单拦截，不发起网络请求
        val safeCheckPlatform = DouyuPlatform(client = mockClient { error("unsafe alias must not hit network") })
        assertNull(safeCheckPlatform.resolveRealRoomIdFromPage("../etc/passwd"))
        assertNull(safeCheckPlatform.resolveRealRoomIdFromPage("6657?a=1"))

        // 保留路径和非房间专题页（无 rid）应拒绝
        assertNull(parseDouyuInputRef("https://www.douyu.com/directory/all"))
        assertNull(parseDouyuInputRef("https://www.douyu.com/topic/S15"))
        assertNull(parseDouyuInputRef("https://www.douyu.com/g_LOL"))
    }

    @Test
    fun `parseDouyuRealRoomIdFromHtml extracts rid from mobile roomInfo and desktop scripts`() {
        val mobileHtml = """
            <html><script>window.__DATA__ = {"roomInfo":{"rid":6979222,"vipId":6657,"roomName":"玩机器"}};</script></html>
        """.trimIndent()
        assertEquals("6979222", parseDouyuRealRoomIdFromHtml(mobileHtml))

        val webHtml = """
            <html><script>var ${'$'}ROOM = {}; ${'$'}ROOM.room_id = 6464361;</script></html>
        """.trimIndent()
        assertEquals("6464361", parseDouyuRealRoomIdFromHtml(webHtml))

        assertNull(parseDouyuRealRoomIdFromHtml("<html><body>challenge</body></html>"))
    }

    @Test
    fun `videoLoop equals 1 is treated as offline even when show_status is 1`() {
        val liveJson = """{"room":{"room_id":"6979222","show_status":1,"videoLoop":0,"nickname":"玩机器","room_name":"CS2"}}"""
        val loopJson = """{"room":{"room_id":"6979222","show_status":1,"videoLoop":1,"nickname":"玩机器","room_name":"轮播回放"}}"""
        val live = checkNotNull(parseRoomInfo(liveJson))
        val loop = checkNotNull(parseRoomInfo(loopJson))

        assertTrue(live.isLiving)
        assertFalse("轮播房间 videoLoop=1 不应视为真实开播", loop.isLiving)
        assertEquals(1, loop.videoLoop)
    }

    @Test
    fun `normalizeRoomId and checkLive resolve and self-heal vanity room IDs and slugs`() = runTest {
        val mobileHtml6657 = """<html><script>{"roomInfo":{"rid":6979222,"vipId":6657}}</script></html>"""
        val mobileHtmlYjj = """<html><script>{"roomInfo":{"rid":485503,"vipId":0}}</script></html>"""
        val betardErrorHtml = """<!DOCTYPE html><html><title>error</title><body>not found</body></html>"""
        val betard6979222Loop = """{"room":{"room_id":"6979222","show_status":1,"videoLoop":1,"nickname":"玩机器","room_name":"录播轮播"}}"""
        val betard485503Live = """{"room":{"room_id":"485503","show_status":1,"videoLoop":0,"nickname":"YJJ","room_name":"冲分"}}"""

        val platform = DouyuPlatform(
            client = mockClient { req ->
                when (req.url.toString()) {
                    "https://www.douyu.com/betard/6657" -> response(req, 200, betardErrorHtml, "text/html")
                    "https://m.douyu.com/6657" -> response(req, 200, mobileHtml6657, "text/html")
                    "https://www.douyu.com/betard/6979222" -> response(req, 200, betard6979222Loop)
                    "https://m.douyu.com/yjj" -> response(req, 200, mobileHtmlYjj, "text/html")
                    "https://www.douyu.com/betard/485503" -> response(req, 200, betard485503Live)
                    else -> response(req, 404, "not found", "text/plain")
                }
            },
        )

        // 1. 导入靓号链接：自动反查为真实房间号 6979222
        assertEquals("6979222", platform.normalizeRoomId("https://www.douyu.com/6657"))

        // 2. 导入字母靓号：自动反查为真实房间号 485503
        assertEquals("485503", platform.normalizeRoomId("https://www.douyu.com/yjj"))

        // 3. 清空缓存模拟老版本已存的靓号 6657：checkLive 与 roomInfo 自动自愈，且轮播判定为未开播
        DouyuRoomAliasCache.clear()
        assertEquals(LiveState.Offline, platform.checkLive("6657"))
        val info = platform.roomInfo("6657")
        assertNotNull(info)
        assertEquals("玩机器", info!!.anchorName)
        assertEquals("6979222", DouyuRoomAliasCache.get("6657"))

        // 4. 正常真实开播房间返回 Living
        assertTrue(platform.checkLive("485503") is LiveState.Living)
    }

    @Test
    fun `resolveStream self-heals legacy vanity room ID when getH5PlayV1 returns error -3`() = runTest {
        val calledPlayPaths = mutableListOf<String>()
        val platform = DouyuPlatform(
            client = mockClient { req ->
                val url = req.url.toString()
                when {
                    url.contains("/getEncryption") -> response(
                        req,
                        200,
                        JSONObject().put(
                            "data",
                            JSONObject()
                                .put("key", "k1")
                                .put("rand_str", "r1")
                                .put("enc_time", 2)
                                .put("is_special", 0)
                                .put("enc_data", "enc1")
                                .put("expire_at", 1_900_000_000L),
                        ).toString(),
                    )
                    url.endsWith("/getH5PlayV1/6657") -> {
                        calledPlayPaths += "/getH5PlayV1/6657"
                        response(req, 200, """{"error":-3,"msg":"房间不存在"}""")
                    }
                    url == "https://m.douyu.com/6657" -> response(
                        req,
                        200,
                        """<html><script>{"roomInfo":{"rid":6979222,"vipId":6657}}</script></html>""",
                        "text/html",
                    )
                    url.endsWith("/getH5PlayV1/6979222") -> {
                        calledPlayPaths += "/getH5PlayV1/6979222"
                        response(
                            req,
                            200,
                            """{"error":0,"msg":"ok","data":{"rtmp_url":"https://hw1.douyucdn.cn/live","rtmp_live":"6979222.flv","rate":0,"rtmp_cdn":"hw-h5"}}""",
                        )
                    }
                    else -> response(req, 404, "not found", "text/plain")
                }
            },
        )

        val stream = platform.resolveStream("6657", quality = null)
        assertEquals(listOf("/getH5PlayV1/6657", "/getH5PlayV1/6979222"), calledPlayPaths)
        assertEquals("https://hw1.douyucdn.cn/live/6979222.flv", stream.url)
        assertEquals("6979222", DouyuRoomAliasCache.get("6657"))
    }
}
