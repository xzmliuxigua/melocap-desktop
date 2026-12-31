package com.liverec.desktop.platform

import com.liverec.desktop.platform.pocket48.Pocket48Cache
import com.liverec.desktop.platform.pocket48.Pocket48InputRef
import com.liverec.desktop.platform.pocket48.Pocket48Platform
import com.liverec.desktop.platform.pocket48.matchPocket48StarByName
import com.liverec.desktop.platform.pocket48.normalizePocket48ResourceUrl
import com.liverec.desktop.platform.pocket48.parsePocket48InputRef
import com.liverec.desktop.platform.pocket48.parsePocket48StarDirectory
import com.liverec.desktop.platform.pocket48.resolvePocket48StreamFormat
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class Pocket48PlatformTest {

    @Before
    fun clearBefore() {
        Pocket48Cache.clear()
    }

    @After
    fun clearAfter() {
        Pocket48Cache.clear()
    }

    private fun mockClient(handler: (Request, String) -> Response): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val bodyStr = req.body?.let { body ->
                    val buf = Buffer()
                    body.writeTo(buf)
                    buf.readUtf8()
                }.orEmpty()
                handler(req, bodyStr)
            })
            .build()

    private fun jsonResponse(request: Request, body: JSONObject, code: Int = 200): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("HTTP $code")
            .body(body.toString().toResponseBody("application/json; charset=utf-8".toMediaType()))
            .build()

    private fun sampleStarDirectoryJson(): JSONObject = JSONObject().put("status", 200).put(
        "content",
        JSONObject().put(
            "starInfo",
            JSONArray()
                .put(
                    JSONObject()
                        .put("userId", 173539393)
                        .put("realName", "国嘉睿")
                        .put("wbName", "SNH48-国嘉睿")
                        .put("groupName", "SNH48")
                        .put("teamName", "Team SII")
                        .put("avatar", "/mediasource/avatar/173539393.jpg")
                        .put("status", 1),
                )
                .put(
                    JSONObject()
                        .put("userId", 100001)
                        .put("realName", "测试同名")
                        .put("wbName", "GNZ48-测试同名")
                        .put("groupName", "GNZ48")
                        .put("teamName", "毕业成员")
                        .put("avatar", "/mediasource/avatar/old.jpg")
                        .put("status", 0),
                )
                .put(
                    JSONObject()
                        .put("userId", 100002)
                        .put("realName", "测试同名")
                        .put("wbName", "SNH48-测试同名")
                        .put("groupName", "SNH48")
                        .put("teamName", "Team NII")
                        .put("avatar", "https://source.48.cn/mediasource/avatar/new.jpg")
                        .put("status", 1),
                ),
        ),
    )

    @Test
    fun `parsePocket48InputRef handles userId, liveId, share links, member names and invalid urls`() {
        assertEquals(Pocket48InputRef.MemberUserId("173539393"), parsePocket48InputRef("173539393"))
        assertEquals(
            Pocket48InputRef.LiveId("1234567890123456789"),
            parsePocket48InputRef("1234567890123456789"),
        )
        assertEquals(
            Pocket48InputRef.LiveId("1234567890123456789"),
            parsePocket48InputRef("来看直播 https://h5.48.cn/2019appshare/memberLiveShare/?id=1234567890123456789 快点进来"),
        )
        assertEquals(
            Pocket48InputRef.MemberUserId("173539393"),
            parsePocket48InputRef("https://h5.48.cn/member/173539393"),
        )
        assertEquals(
            Pocket48InputRef.MemberName("SNH48-国嘉睿"),
            parsePocket48InputRef("SNH48-国嘉睿"),
        )
        assertNull(parsePocket48InputRef("https://live.bilibili.com/12345"))
        assertNull(parsePocket48InputRef(""))
    }

    @Test
    fun `parsePocket48StarDirectory and matchPocket48StarByName prefer active member and normalize avatars`() {
        val stars = parsePocket48StarDirectory(sampleStarDirectoryJson().toString())
        assertNotNull(stars)
        assertEquals(3, stars!!.size)
        assertEquals(
            "https://source.48.cn/mediasource/avatar/173539393.jpg",
            stars[0].avatarUrl,
        )
        assertEquals("173539393", matchPocket48StarByName(stars, "国嘉睿")?.userId)
        assertEquals("173539393", matchPocket48StarByName(stars, "SNH48-国嘉睿")?.userId)
        assertEquals("173539393", matchPocket48StarByName(stars, "嘉睿")?.userId)
        assertEquals("100002", matchPocket48StarByName(stars, "测试同名")?.userId)
        assertNull(matchPocket48StarByName(stars, "不"))
    }

    @Test
    fun `normalizePocket48ResourceUrl and resolvePocket48StreamFormat map protocols cleanly`() {
        assertEquals(
            "https://source.48.cn/a/b.jpg",
            normalizePocket48ResourceUrl("/a/b.jpg"),
        )
        assertEquals(
            "https://cdn.example.com/a.jpg",
            normalizePocket48ResourceUrl("https://cdn.example.com/a.jpg"),
        )
        assertEquals(
            StreamFormat.RTMP,
            resolvePocket48StreamFormat("rtmp://idol.tv.48.cn/asia-snh48-4/snh48-173539393?wsSecret=abc"),
        )
        assertEquals(
            StreamFormat.FLV,
            resolvePocket48StreamFormat("https://idol.tv.48.cn/live/test.flv?token=1"),
        )
        assertEquals(
            StreamFormat.TS,
            resolvePocket48StreamFormat("https://idol.tv.48.cn/live/test.m3u8?token=1"),
        )
    }

    @Test
    fun `normalizeRoomId resolves member name and share liveId into canonical userId`() = runTest {
        val client = mockClient { req, body ->
            when {
                req.url.encodedPath.endsWith("group_team_star") -> jsonResponse(req, sampleStarDirectoryJson())
                req.url.encodedPath.endsWith("getLiveOne") -> {
                    val liveId = JSONObject(body).optString("liveId")
                    jsonResponse(
                        req,
                        JSONObject().put("status", 200).put(
                            "content",
                            JSONObject()
                                .put("liveId", liveId)
                                .put("title", "今晚电台")
                                .put("user", JSONObject().put("userId", "173539393").put("userName", "SNH48-国嘉睿")),
                        ),
                    )
                }
                else -> jsonResponse(req, JSONObject().put("status", 200).put("content", JSONObject()))
            }
        }
        val platform = Pocket48Platform(client = client, nowMillis = { 10_000L })

        assertEquals("173539393", platform.normalizeRoomId("国嘉睿"))
        assertEquals("173539393", platform.normalizeRoomId("https://h5.48.cn/live?id=1234567890123456789"))
        assertEquals("173539393", platform.normalizeRoomId("173539393"))
        // 4~12 digit numeric userId not present in cached star directory still passes through cleanly
        assertEquals("99887766", platform.normalizeRoomId("99887766"))
    }

    @Test
    fun `checkLive caches live list for 6 seconds and treats review entries as offline`() = runTest {
        var now = 100_000L
        val liveListCalls = AtomicInteger(0)
        val client = mockClient { req, _ ->
            if (req.url.encodedPath.endsWith("getLiveList")) {
                liveListCalls.incrementAndGet()
                jsonResponse(
                    req,
                    JSONObject().put("status", 200).put(
                        "content",
                        JSONObject().put(
                            "liveList",
                            JSONArray()
                                .put(
                                    JSONObject()
                                        .put("liveId", "9999000011112222333")
                                        .put("title", "正在直播中")
                                        .put("review", false)
                                        .put("ctime", "1700000000000")
                                        .put(
                                            "userInfo",
                                            JSONObject()
                                                .put("userId", "173539393")
                                                .put("nickname", "SNH48-国嘉睿")
                                                .put("avatar", "/mediasource/avatar/173539393.jpg"),
                                        ),
                                )
                                .put(
                                    JSONObject()
                                        .put("liveId", "9999000011112222444")
                                        .put("title", "已转回放")
                                        .put("review", true)
                                        .put("ctime", "1700000000000")
                                        .put(
                                            "userInfo",
                                            JSONObject().put("userId", "100002").put("nickname", "SNH48-测试同名"),
                                        ),
                                ),
                        ),
                    ),
                )
            } else {
                jsonResponse(req, JSONObject().put("status", 200).put("content", JSONObject()))
            }
        }
        val platform = Pocket48Platform(client = client, nowMillis = { now })

        val state1 = platform.checkLive("173539393")
        assertTrue(state1 is LiveState.Living)
        assertEquals(1700000000000L, (state1 as LiveState.Living).liveStartAtMillis)

        // Within 6s TTL: second member reuses cached getLiveList without extra network request
        now += 2_000L
        assertEquals(LiveState.Offline, platform.checkLive("100002"))
        assertEquals(LiveState.Offline, platform.checkLive("999999"))
        assertEquals(1, liveListCalls.get())

        // After 6s TTL: refreshes from server
        now += 5_000L
        assertTrue(platform.checkLive("173539393") is LiveState.Living)
        assertEquals(2, liveListCalls.get())
    }

    @Test
    fun `resolveStream returns RTMP stream with empty headers and throws StreamNotAvailableException when offline`() = runTest {
        val client = mockClient { req, _ ->
            when {
                req.url.encodedPath.endsWith("getLiveList") -> jsonResponse(
                    req,
                    JSONObject().put("status", 200).put(
                        "content",
                        JSONObject().put(
                            "liveList",
                            JSONArray().put(
                                JSONObject()
                                    .put("liveId", "8888000011112222333")
                                    .put("title", "练舞休息")
                                    .put("review", false)
                                    .put("ctime", "1700000001000")
                                    .put(
                                        "userInfo",
                                        JSONObject().put("userId", "173539393").put("nickname", "SNH48-国嘉睿"),
                                    ),
                            ),
                        ),
                    ),
                )
                req.url.encodedPath.endsWith("getLiveOne") -> jsonResponse(
                    req,
                    JSONObject().put("status", 200).put(
                        "content",
                        JSONObject()
                            .put("liveId", "8888000011112222333")
                            .put("title", "练舞休息")
                            .put("review", false)
                            .put("playStreamPath", "rtmp://idol.tv.48.cn/asia-snh48-4/snh48-173539393?wsSecret=xyz")
                            .put(
                                "user",
                                JSONObject()
                                    .put("userId", "173539393")
                                    .put("userName", "SNH48-国嘉睿")
                                    .put("userAvatar", "/mediasource/avatar/173539393.jpg"),
                            ),
                    ),
                )
                else -> jsonResponse(req, JSONObject().put("status", 200).put("content", JSONObject()))
            }
        }
        val platform = Pocket48Platform(client = client, nowMillis = { 50_000L })

        val stream = platform.resolveStream("173539393", QUALITY_AUTO)
        assertEquals(StreamFormat.RTMP, stream.format)
        assertTrue(stream.headers.isEmpty())
        assertEquals("rtmp://idol.tv.48.cn/asia-snh48-4/snh48-173539393?wsSecret=xyz", stream.url)
        assertEquals("练舞休息", stream.roomTitle)
        assertEquals("SNH48-国嘉睿", stream.anchorName)

        var threwNotAvailable = false
        try {
            platform.resolveStream("777777", QUALITY_AUTO)
        } catch (_: StreamNotAvailableException) {
            threwNotAvailable = true
        }
        assertTrue(threwNotAvailable)
    }

    @Test
    fun `roomInfo falls back to star directory and member history when offline`() = runTest {
        val client = mockClient { req, body ->
            when {
                req.url.encodedPath.endsWith("getLiveList") -> {
                    val isRecord = JSONObject(body).optBoolean("record", false)
                    val list = if (isRecord) {
                        JSONArray().put(
                            JSONObject()
                                .put("liveId", "7777000011112222333")
                                .put("title", "历史回放标题")
                                .put(
                                    "userInfo",
                                    JSONObject()
                                        .put("userId", "987654")
                                        .put("nickname", "历史成员")
                                        .put("avatar", "/mediasource/avatar/987654.jpg"),
                                ),
                        )
                    } else {
                        JSONArray()
                    }
                    jsonResponse(req, JSONObject().put("status", 200).put("content", JSONObject().put("liveList", list)))
                }
                req.url.encodedPath.endsWith("group_team_star") -> jsonResponse(req, sampleStarDirectoryJson())
                else -> jsonResponse(req, JSONObject().put("status", 200).put("content", JSONObject()))
            }
        }
        val platform = Pocket48Platform(client = client, nowMillis = { 80_000L })

        val starInfo = platform.roomInfo("173539393")
        assertNotNull(starInfo)
        assertEquals("SNH48-国嘉睿", starInfo!!.anchorName)
        assertEquals("https://source.48.cn/mediasource/avatar/173539393.jpg", starInfo.avatarUrl)

        val historyInfo = platform.roomInfo("987654")
        assertNotNull(historyInfo)
        assertEquals("历史成员", historyInfo!!.anchorName)
        assertEquals("历史回放标题", historyInfo.title)
        assertEquals("https://source.48.cn/mediasource/avatar/987654.jpg", historyInfo.avatarUrl)
    }
}
