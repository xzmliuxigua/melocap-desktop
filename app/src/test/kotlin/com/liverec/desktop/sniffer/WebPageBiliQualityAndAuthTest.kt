package com.liverec.desktop.sniffer

import com.liverec.desktop.platform.PlatformId
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

class WebPageBiliQualityAndAuthTest {
    @Test
    fun `all seven saved credentials are injected only into their platform domain`() = runBlocking {
        val cases = listOf(
            Triple(PlatformId.BILIBILI, "bilibili.com", "SESSDATA"),
            Triple(PlatformId.DOUYIN, "douyin.com", "sessionid_ss"),
            Triple(PlatformId.KUAISHOU, "kuaishou.com", "kuaishou.server.web_st"),
            Triple(PlatformId.HUYA, "huya.com", "udb_uid"),
            Triple(PlatformId.DOUYU, "douyu.com", "acf_auth"),
            Triple(PlatformId.XIAOHONGSHU, "xiaohongshu.com", "web_session"),
            Triple(PlatformId.MISSEVAN, "missevan.com", "MISSEVAN_SESSION"),
        )
        for ((platform, domain, marker) in cases) {
            val page = "https://www.$domain/media/item"
            val requestedPlatforms = mutableListOf<PlatformId>()
            val engine = WebPageSnifferEngine(credentialProvider = {
                requestedPlatforms.add(it)
                "$marker=mock%2Cvalue==; opt=on; bad\nname=x; cr=a\rb; nul=x\u0000; ctrl=x\u007F; __Host-id=x; invalid"
            })
            val commands = mutableListOf<String>()
            val auth = engine.preparePageAuth(page) { method, params ->
                commands.add(method)
                when (method) {
                    "Network.getCookies" -> {
                        assertEquals(page, params.getJSONArray("urls").getString(0))
                        cookieReply()
                    }
                    "Network.setCookies" -> {
                        val cookies = params.getJSONArray("cookies")
                        assertEquals(2, cookies.length())
                        assertEquals(marker, cookies.getJSONObject(0).getString("name"))
                        assertEquals("mock%2Cvalue==", cookies.getJSONObject(0).getString("value"))
                        assertEquals("opt", cookies.getJSONObject(1).getString("name"))
                        for (i in 0 until cookies.length()) {
                            val cookie = cookies.getJSONObject(i)
                            assertEquals(".$domain", cookie.getString("domain"))
                            assertEquals("/", cookie.getString("path"))
                            assertTrue(cookie.getBoolean("secure"))
                        }
                        JSONObject()
                    }
                    else -> error("Unexpected CDP method: $method")
                }
            }
            assertEquals(listOf(platform), requestedPlatforms)
            assertEquals(listOf("Network.getCookies", "Network.setCookies"), commands)
            assertFalse(auth.isGuestSession)
            assertTrue(auth.hint.contains(platform.displayName))
            assertFalse(auth.hint.contains("mock%2Cvalue"))
        }
    }

    @Test
    fun `a manual browser login wins including secure cookies on an http entry URL`() = runBlocking {
        val engine = WebPageSnifferEngine(credentialProvider = { error("Must not read app credentials") })
        val auth = engine.preparePageAuth("http://bilibili.com/video/one") { method, params ->
            assertEquals("Network.getCookies", method)
            val urls = params.getJSONArray("urls")
            assertEquals("http://bilibili.com/video/one", urls.getString(0))
            assertEquals("https://bilibili.com/video/one", urls.getString(1))
            cookieReply(browserCookie("DedeUserID", "popup-account", expires = 4_102_444_800.0))
        }
        assertFalse(auth.isGuestSession)
        assertTrue(auth.hint.contains("复用"))
    }

    @Test
    fun `unmapped domains never get app credentials even when they resemble a platform`() = runBlocking {
        val engine = WebPageSnifferEngine(credentialProvider = { error("Must not read app credentials") })
        val auth = engine.preparePageAuth("https://bilibili.com.invalid/video") { method, _ ->
            assertEquals("Network.getCookies", method)
            cookieReply(browserCookie("custom_sid", "popup-session"))
        }
        assertFalse(auth.isGuestSession)
        val guest = engine.preparePageAuth("https://notbilibili.com/video") { method, _ ->
            assertEquals("Network.getCookies", method)
            cookieReply(browserCookie("tracking", "persistent", expires = 4_102_444_800.0))
        }
        assertTrue(guest.isGuestSession)
    }

    @Test
    fun `Xiaohongshu guest a1 cookie does not prevent Settings session injection`() = runBlocking {
        val engine = WebPageSnifferEngine(credentialProvider = { platform ->
            assertEquals(PlatformId.XIAOHONGSHU, platform)
            "web_session=from-settings"
        })
        val commands = mutableListOf<String>()
        val auth = engine.preparePageAuth("https://www.xiaohongshu.com/explore/one") { method, params ->
            commands.add(method)
            when (method) {
                "Network.getCookies" -> cookieReply(browserCookie("a1", "anonymous"))
                "Network.setCookies" -> {
                    val cookies = params.getJSONArray("cookies")
                    assertEquals(1, cookies.length())
                    val cookie = cookies.getJSONObject(0)
                    assertEquals("web_session", cookie.getString("name"))
                    assertEquals("from-settings", cookie.getString("value"))
                    assertEquals(".xiaohongshu.com", cookie.getString("domain"))
                    JSONObject()
                }
                else -> error("Unexpected CDP method: $method")
            }
        }
        assertEquals(listOf("Network.getCookies", "Network.setCookies"), commands)
        assertFalse(auth.isGuestSession)
    }

    @Test
    fun `sensitive platform subdomains skip browser cookies and Settings credentials`() = runBlocking {
        val engine = WebPageSnifferEngine(credentialProvider = { error("Must not read app credentials for $it") })
        for (page in listOf(
            "https://passport.bilibili.com/login",
            "https://pay.bilibili.com/checkout",
            "https://pay.douyin.com/checkout",
            "https://login.douyin.com/",
            "https://auth.kuaishou.com/",
            "https://pay.douyu.com/",
            "https://sso.huya.com/",
        )) {
            val auth = engine.preparePageAuth(page) { method, _ -> error("Unexpected $method for $page") }
            assertEquals(page, "此站点不读取或同步登录态", auth.hint)
        }
    }

    @Test
    fun `normal media hosts are not sensitive cookie hosts`() {
        for (host in listOf("www.bilibili.com", "live.bilibili.com", "space.bilibili.com", "www.douyin.com")) {
            assertFalse(host, WebPageSnifferUtils.isSensitiveCookieHost(host))
        }
    }

    @Test
    fun `expired markers do not prevent injection but a failed cookie query does`() = runBlocking {
        val engine = WebPageSnifferEngine(credentialProvider = { "sessionid=from-settings" })
        val injected = engine.preparePageAuth("https://www.douyin.com/video/one") { method, _ ->
            when (method) {
                "Network.getCookies" -> cookieReply(browserCookie("sessionid", "expired", expires = 1.0))
                "Network.setCookies" -> JSONObject()
                else -> error("Unexpected CDP method: $method")
            }
        }
        assertFalse(injected.isGuestSession)
        val unknown = engine.preparePageAuth("https://www.douyin.com/video/one") { method, _ ->
            assertEquals("Network.getCookies", method)
            null
        }
        assertTrue(unknown.hint.contains("无法确认"))
    }

    @Test
    fun `Bilibili JSON keeps all ten quality tiers and same height codecs ordered by bandwidth`() {
        val videos = JSONArray()
        val tiers = listOf(
            16 to 360, 32 to 480, 64 to 720, 80 to 1080, 112 to 1080, 116 to 1080,
            120 to 2160, 125 to 2160, 126 to 2160, 127 to 4320,
        )
        for ((id, height) in tiers) videos.put(track(id, height, id * 10_000, "avc1.640028"))
        videos.put(track(80, 1080, 2_100_000, "hev1.1.6.L120", "-hevc"))
        videos.put(track(80, 1080, 2_400_000, "av01.0.08M.08", "-av1"))
        val dash = JSONObject().put("duration", 120).put("video", videos)
            .put("audio", JSONArray().put(track(30280, 0, 192_000, "mp4a.40.2")))
        val result = WebPageDashExtractor.parseBilibiliPlayInfoJson(
            JSONObject().put("result", JSONObject().put("video_info", JSONObject().put("dash", dash))).toString(),
            "https://www.bilibili.com/video/BV123?s=1", "示例_哔哩哔哩", "TestUA",
        )
        val captured = result.resources.filter { it.kind == SnifferResourceKind.VIDEO }
        assertEquals(12, captured.size)
        assertEquals(
            listOf("8K", "杜比视界", "HDR", "4K", "1080P", "1080P", "1080P60", "1080P+", "1080P", "720P", "480P", "360P"),
            captured.map { it.formatBadge.substringBefore('·') },
        )
        assertEquals(listOf("AV1", "HEVC", "AVC", "AVC", "AVC"), captured.filter { it.qualityHeight == 1080 }.map { it.codecLabel })
        assertEquals("https://www.bilibili.com/", captured.first().referer)
        assertEquals("示例_8K.mp4", captured.first().suggestedFilename)
        assertEquals("https://cdn.example/30280.m4s", captured.first().companionAudioUrl)
        assertTrue(captured.all { it.contentLength > 0 })
    }

    @Test
    fun `only unambiguous backups of emitted DASH tracks are suppressed`() {
        val video = track(80, 1080, 2_400_000, "avc1")
            .put("backup_url", JSONArray().put("https://backup.example/80.m4s?sig=1").put("https://cdn.example/30216.m4s"))
        val unselectedAudio = track(30216, 0, 64_000, "mp4a").put("backupUrl", JSONArray().put("https://backup.example/30216.m4s"))
        val selectedAudio = track(30280, 0, 192_000, "mp4a").put("backupUrl", JSONArray().put("https://backup.example/30280.m4s"))
        val duplicate = track(80, 1080, 1_000_000, "hev1").put("backupUrl", JSONArray().put("https://backup.example/unemitted.m4s"))
        val dash = JSONObject().put("video", JSONArray().put(duplicate).put(video))
            .put("audio", JSONArray().put(unselectedAudio).put(selectedAudio))
        val result = WebPageDashExtractor.parseBilibiliPlayInfoJson(
            JSONObject().put("data", JSONObject().put("dash", dash)).toString(),
            "https://www.bilibili.com/video/BV123", "演示", "TestUA",
        )
        assertEquals(setOf("https://backup.example/80.m4s?sig=1", "https://backup.example/30280.m4s"), result.knownDashUrls)
    }

    @Test
    fun `a skipped Bilibili mcdn base URL is suppressed when its backup is emitted`() {
        val base = "https://mcdn.bilivideo.cn/80.m4s"
        val backup = "https://cdn.example/80.m4s"
        val result = WebPageDashExtractor.parseBilibiliPlayInfoJson(
            """{"data":{"dash":{"video":[{"id":80,"baseUrl":"$base","backupUrl":["$backup"]}]}}}""",
            "https://www.bilibili.com/video/BV123", "演示", "TestUA",
        )
        assertEquals(backup, result.resources.single().url)
        assertEquals(setOf(base), result.knownDashUrls)
    }

    @Test
    fun `HLS master variants resolve relative URIs and keep query distinct qualities`() {
        val playlist = "https://cdn.example/stations/event/master.m3u8?sig=abc"
        val variants = WebPageDashExtractor.parseMasterM3u8Variants(
            """
            #EXTM3U
            #EXT-X-STREAM-INF:RESOLUTION=854x480,BANDWIDTH=800000
            ./media.m3u8?q=sd
            #EXT-X-STREAM-INF:CODECS="avc1.640028,mp4a.40.2",BANDWIDTH=2100000,RESOLUTION=1920x1080
            https://mirror.example/low-bitrate/hd.m3u8
            #EXT-X-STREAM-INF:RESOLUTION=1280x720,BANDWIDTH=3000000
            ../720/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080,CODECS="hvc1.1.6.L120,mp4a.40.2"
            ./media.m3u8?q=hd
            #EXT-X-STREAM-INF:BANDWIDTH=9000000,RESOLUTION=3840x2160
            https://user:pass@cdn.example/bad.m3u8
            """.trimIndent(), playlist, "https://site.example/watch?private=yes", "赛事", "TestUA",
        )
        assertEquals(listOf(1080, 1080, 720, 480), variants.map { it.qualityHeight })
        assertEquals(listOf("1080P·HLS", "1080P·HLS", "720P·HLS", "480P·HLS"), variants.map { it.formatBadge })
        assertEquals(
            listOf("https://cdn.example/stations/event/media.m3u8?q=hd", "https://mirror.example/low-bitrate/hd.m3u8",
                "https://cdn.example/stations/720/index.m3u8", "https://cdn.example/stations/event/media.m3u8?q=sd"),
            variants.map { it.url },
        )
        assertEquals(listOf("HEVC", "AVC", null, null), variants.map { it.codecLabel })
        assertEquals(4, variants.map { it.dedupKey }.toSet().size)
        assertTrue(variants.all { it.referer == "https://site.example/" && it.userAgent == "TestUA" })
        assertTrue(WebPageDashExtractor.parseMasterM3u8Variants(
            "#EXTM3U\n#EXTINF:5.0,\na.ts", playlist, playlist, "节目", "TestUA",
        ).isEmpty())
    }

    @Test
    fun `Xiaohongshu DOM metadata expands every valid stream across codec groups`() {
        val stream = JSONObject()
            .put("h264", JSONArray()
                .put(JSONObject().put("height", 480).put("masterUrl", "https://cdn.example/lo.mp4"))
                .put(JSONObject().put("height", 1080).put("videoBitrate", 2_400_000).put("masterUrl", "https://cdn.example/avc.mp4")))
            .put("h265", JSONArray().put(JSONObject().put("height", 1080).put("videoBitrate", 3_400_000)
                .put("masterUrl", "blob:unusable").put("backupUrls", JSONArray().put("//cdn.example/hevc.mp4"))))
            .put("av1", JSONArray().put(JSONObject().put("height", 2160).put("masterUrl", "https://cdn.example/av1.mp4")))
        val page = "https://www.xiaohongshu.com/explore/one"
        val result = WebPageDashExtractor.parseStructuredMedia(
            JSONObject().put("href", page).put("title", "小红书笔记")
                .put("xiaohongshuStreams", JSONArray().put(stream).put(stream)), page, "TestUA",
        ).resources
        assertEquals(listOf(2160, 1080, 1080, 480), result.map { it.qualityHeight })
        assertEquals(listOf("AV1", "HEVC", "AVC", "AVC"), result.map { it.codecLabel })
        assertEquals("https://cdn.example/hevc.mp4", result[1].url)
        assertTrue(result[1].formatBadge.contains("1080P"))
    }

    @Test
    fun `HTTP first hop never forwards an HTTPS Referer`() = runBlocking {
        val requests = CopyOnWriteArrayList<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("".toResponseBody()).build()
        }.build()
        SnifferHttpTransport.openWithSafeRedirects(
            client, SnifferRequestContext("http://media.example/start", "HTTPS://page.example/watch"),
        ).use { assertEquals(200, it.code) }
        assertEquals(1, requests.size)
        assertNull(requests.single().header("Referer"))
    }

    @Test
    fun `leading-zero IPv4 redirect alias is rejected before requesting that host`() = runBlocking {
        val requests = CopyOnWriteArrayList<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request)
            val redirect = request.url.host == "public.example"
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(if (redirect) 302 else 200).message(if (redirect) "Found" else "OK")
                .apply { if (redirect) header("Location", "http://0177.0.0.1/fixture") }
                .body("".toResponseBody()).build()
        }.build()
        val failure = runCatching {
            SnifferHttpTransport.openWithSafeRedirects(client, SnifferRequestContext("https://public.example/start")).use { }
        }.exceptionOrNull()
        assertTrue("Expected IOException, got $failure", failure is IOException)
        assertEquals(listOf("public.example"), requests.map { it.url.host })
    }

    @Test
    fun `CDP cookie cache isolates sibling and exact path cookies`() = runBlocking {
        val calls = mutableListOf<String>()
        val cache = WebPageCookieCache(isSessionActive = { true }) { _, url ->
            calls.add(url)
            when (url) {
                "https://cdn.example/a/master.m3u8" -> JSONArray().put(browserCookie("sid", "a", path = "/a"))
                "https://cdn.example/b/master.m3u8" -> JSONArray().put(browserCookie("sid", "b", path = "/b"))
                "https://cdn.example/a/hd.m3u8" -> JSONArray()
                    .put(browserCookie("sid", "a", path = "/a"))
                    .put(browserCookie("variant", "hd", path = "/a/hd.m3u8"))
                else -> error("Unexpected cookie scope: $url")
            }
        }
        assertEquals("sid=a", cache.header("sid", "https://cdn.example/a/master.m3u8"))
        assertEquals("sid=b", cache.header("sid", "https://cdn.example/b/master.m3u8"))
        assertEquals("variant=hd; sid=a", cache.header("sid", "https://cdn.example/a/hd.m3u8"))
        assertEquals("sid=a", cache.header("sid", "https://CDN.EXAMPLE:443/a/master.m3u8?query=1"))
        assertEquals(3, calls.size)
    }

    @Test
    fun `CDP cookie cache discards cookies with non-ASCII names or values`() = runBlocking {
        val cache = WebPageCookieCache(isSessionActive = { true }) { _, _ ->
            JSONArray()
                .put(browserCookie("sid", "mock%2Cvalue=="))
                .put(browserCookie("会话", "anonymous"))
                .put(browserCookie("pref", "中文"))
        }
        assertEquals("sid=mock%2Cvalue==", cache.header("sid", "https://cdn.example/image.png"))
    }

    @Test
    fun `rich capture replaces raw metadata without keeping a different audio tracks cookie`() {
        val raw = CapturedResource(
            id = "stable-id", url = "https://cdn.example/video.m4s", host = "cdn.example",
            kind = SnifferResourceKind.VIDEO, formatBadge = "DASH·合流", extension = "mp4",
            contentType = "video/mp4", suggestedFilename = "video.mp4", cookieHeader = "session=old",
            companionAudioUrl = "https://cdn.example/a/audio.m4s", companionAudioCookieHeader = "audio=a",
        )
        val structured = raw.copy(
            id = "new-id", qualityHeight = 2160, codecLabel = "HEVC", formatBadge = "4K·合流",
            cookieHeader = "session=new", companionAudioUrl = "https://cdn.example/b/audio.m4s",
            companionAudioCookieHeader = null,
        )
        val merged = raw.mergeWebCapture(structured)
        assertEquals("stable-id", merged.id)
        assertEquals("4K·合流", merged.formatBadge)
        assertEquals(2160, merged.qualityHeight)
        assertEquals("HEVC", merged.codecLabel)
        assertEquals("session=new", merged.cookieHeader)
        val lateRaw = raw.copy(cookieHeader = null)
        val unchanged = merged.mergeWebCapture(lateRaw)
        assertEquals(structured.companionAudioUrl, unchanged.companionAudioUrl)
        assertNull(unchanged.companionAudioCookieHeader)
        assertEquals("4K·合流", unchanged.formatBadge)
        assertEquals("session=new", unchanged.cookieHeader)
    }

    @Test
    fun `standalone SVG is an image but UI SVG assets remain noise`() {
        val image = SnifferClassifier.classify("https://cdn.example/illustrations/map.svg", 200, "image/svg+xml", contentLength = 8192)
        assertNotNull(image)
        assertEquals(ResourceClassification(SnifferResourceKind.IMAGE, "SVG", "svg"), image)
        for (path in listOf("/logo.svg", "/favicon.svg", "/icons/hamburger.svg", "/assets/ui-sprite.svg")) {
            assertNull(SnifferClassifier.classify("https://cdn.example$path", 200, "image/svg+xml", contentLength = 8192))
        }
        assertNull(SnifferClassifier.classify("https://cdn.example/pixel.svg", 200, "image/svg+xml", contentLength = 32))
    }

    private fun track(id: Int, height: Int, bandwidth: Int, codec: String, suffix: String = "") = JSONObject()
        .put("id", id).put("height", height).put("bandwidth", bandwidth).put("codecs", codec)
        .put("base_url", "https://cdn.example/$id$suffix.m4s")

    private fun browserCookie(name: String, value: String, expires: Double = -1.0, path: String = "/") = JSONObject()
        .put("name", name).put("value", value).put("path", path).put("expires", expires).put("session", expires < 0)

    private fun cookieReply(vararg cookies: JSONObject) = JSONObject().put("cookies", JSONArray(cookies.toList()))
}
