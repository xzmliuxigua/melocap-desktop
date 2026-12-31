package com.liverec.daemon

import com.liverec.desktop.core.Http
import com.liverec.desktop.platform.PlatformId
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicReference

class DaemonSecurityAndPathTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val token = DaemonStateFile.generateToken()
    private lateinit var rootDir: File
    private lateinit var sessionManager: DaemonSessionManager
    private lateinit var monitorService: DaemonMonitorService
    private lateinit var server: DaemonHttpServer

    @Before
    fun setUp() {
        rootDir = temp.newFolder("recordings")
        val ref = AtomicReference<DaemonHttpServer?>()
        sessionManager = DaemonSessionManager(defaultRecordingRoot = rootDir, eventSink = { ev -> ref.get()?.broadcastEvent(ev) })
        monitorService = DaemonMonitorService(sessionManager, { }, temp.newFile("daemon-monitor.json"))
        server = DaemonHttpServer(token, sessionManager, monitorService, { })
        ref.set(server)
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
        monitorService.shutdown()
        kotlinx.coroutines.runBlocking { sessionManager.shutdownAllAndJoin(3_000L) }
    }

    @Test
    fun blocksPathTraversalAndWindowsReservedRoomIds() {
        val base = "http://127.0.0.1:${server.port}"
        val badRoomIds = listOf("../../evil", "..\\windows", "CON", "NUL.txt", "a/b")
        for (roomId in badRoomIds) {
            val body = JSONObject()
                .put("platform", PlatformId.BILIBILI.key)
                .put("roomId", roomId)
                .put("sessionDir", File(rootDir, "ok").absolutePath)
            val resp = Http.client.newCall(
                Request.Builder()
                    .url("$base/v1/sessions/start")
                    .header(DaemonProtocol.TOKEN_HEADER, token)
                    .post(body.toString().toRequestBody("application/json".toMediaType()))
                    .build(),
            ).execute()
            assertEquals("Expected 400 for roomId='$roomId'", 400, resp.code)
            resp.close()
        }

        // sessionDir 逃逸出录制根目录
        val outsideDir = temp.newFolder("outside")
        val escapeBody = JSONObject()
            .put("platform", PlatformId.BILIBILI.key)
            .put("roomId", "12345")
            .put("sessionDir", outsideDir.absolutePath)
            .put("recordingRoot", rootDir.absolutePath)
        val escapeResp = Http.client.newCall(
            Request.Builder()
                .url("$base/v1/sessions/start")
                .header(DaemonProtocol.TOKEN_HEADER, token)
                .post(escapeBody.toString().toRequestBody("application/json".toMediaType()))
                .build(),
        ).execute()
        assertEquals(403, escapeResp.code)
        escapeResp.close()
    }

    @Test
    fun masksCookiesOnGetPreservesOnMaskPutAndClearsOnDisarm() {
        val base = "http://127.0.0.1:${server.port}"
        // 1. PUT 写入真实 Cookie
        val put1 = JSONObject()
            .put("monitoringEnabled", false)
            .put("cookies", JSONObject().put("bilibili", "SESSDATA=real_secret_token"))
            .put("streamers", JSONArray().put(JSONObject().put("platform", "bilibili").put("roomId", "12345").put("displayName", "测试主播")))
        val r1 = Http.client.newCall(
            Request.Builder()
                .url("$base/v1/monitor/config")
                .header(DaemonProtocol.TOKEN_HEADER, token)
                .put(put1.toString().toRequestBody("application/json".toMediaType()))
                .build(),
        ).execute()
        assertEquals(200, r1.code)
        val resp1 = JSONObject(r1.body!!.string())
        r1.close()
        assertEquals(DaemonCookieVault.MASK, resp1.getJSONObject("cookies").getString("bilibili"))
        assertEquals("SESSDATA=real_secret_token", DaemonCookieVault.cookieFor(PlatformId.BILIBILI))

        // 2. GET 必须脱敏为 "***"
        val rGet = Http.client.newCall(
            Request.Builder().url("$base/v1/monitor/config").header(DaemonProtocol.TOKEN_HEADER, token).build(),
        ).execute()
        val getJson = JSONObject(rGet.body!!.string())
        rGet.close()
        assertEquals(DaemonCookieVault.MASK, getJson.getJSONObject("cookies").getString("bilibili"))
        assertFalse(getJson.toString().contains("real_secret_token"))

        // 3. PUT 传回 "***" 必须保留旧 Cookie
        val put2 = JSONObject()
            .put("cookies", JSONObject().put("bilibili", DaemonCookieVault.MASK))
        val r2 = Http.client.newCall(
            Request.Builder()
                .url("$base/v1/monitor/config")
                .header(DaemonProtocol.TOKEN_HEADER, token)
                .put(put2.toString().toRequestBody("application/json".toMediaType()))
                .build(),
        ).execute()
        assertEquals(200, r2.code)
        r2.close()
        assertEquals("SESSDATA=real_secret_token", DaemonCookieVault.cookieFor(PlatformId.BILIBILI))

        // 4. PUT 含非法房间号必须拒绝
        val putBad = JSONObject()
            .put("streamers", JSONArray().put(JSONObject().put("platform", "bilibili").put("roomId", "CON")))
        val rBad = Http.client.newCall(
            Request.Builder()
                .url("$base/v1/monitor/config")
                .header(DaemonProtocol.TOKEN_HEADER, token)
                .put(putBad.toString().toRequestBody("application/json".toMediaType()))
                .build(),
        ).execute()
        assertEquals(400, rBad.code)
        rBad.close()

        // 5. disarm 必须清空内存敏感 Cookie
        val rDisarm = Http.client.newCall(
            Request.Builder().url("$base/v1/monitor/disarm").header(DaemonProtocol.TOKEN_HEADER, token).post(ByteArray(0).toRequestBody()).build(),
        ).execute()
        assertEquals(200, rDisarm.code)
        val disarmJson = JSONObject(rDisarm.body!!.string())
        rDisarm.close()
        assertFalse(disarmJson.getBoolean("hasCookies"))
        assertTrue(DaemonCookieVault.cookieFor(PlatformId.BILIBILI) == null)
    }

    @Test
    fun daemonStreamSpecStripsCookieHeader() {
        val spec = DaemonStreamSpec.fromJson(
            JSONObject()
                .put("url", "http://127.0.0.1:9999/live.flv")
                .put("format", "FLV")
                .put("headers", JSONObject().put("cookie", "secret=1").put("Referer", "https://live.bilibili.com/")),
        )!!
        val info = spec.toStreamInfo()
        assertFalse(info.headers.keys.any { it.equals("Cookie", ignoreCase = true) })
        assertEquals("https://live.bilibili.com/", info.headers["Referer"])
    }
}
