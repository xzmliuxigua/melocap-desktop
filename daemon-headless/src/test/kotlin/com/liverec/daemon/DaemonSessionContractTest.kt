package com.liverec.daemon

import com.liverec.desktop.core.Http
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.danmaku.GiftMeta
import com.liverec.desktop.data.SEGMENT_NEVER
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.Flv
import com.liverec.desktop.recorder.FlvTag
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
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
import java.io.BufferedOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class DaemonSessionContractTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val token = DaemonStateFile.generateToken()
    private lateinit var rootDir: File
    private lateinit var sessionManager: DaemonSessionManager
    private lateinit var monitorService: DaemonMonitorService
    private lateinit var server: DaemonHttpServer
    private lateinit var flvServer: ServerSocket
    private val flvRunning = AtomicBoolean(true)

    @Before
    fun setUp() {
        rootDir = temp.newFolder("recordings")
        val ref = AtomicReference<DaemonHttpServer?>()
        sessionManager = DaemonSessionManager(defaultRecordingRoot = rootDir, eventSink = { ev -> ref.get()?.broadcastEvent(ev) })
        monitorService = DaemonMonitorService(sessionManager, { }, temp.newFile("daemon-monitor.json"))
        server = DaemonHttpServer(token, sessionManager, monitorService, { })
        ref.set(server)
        server.start()
        startSyntheticFlvServer()
    }

    @After
    fun tearDown() {
        flvRunning.set(false)
        runCatching { flvServer.close() }
        server.close()
        monitorService.shutdown()
        kotlinx.coroutines.runBlocking { sessionManager.shutdownAllAndJoin(5_000L) }
    }

    private fun startSyntheticFlvServer() {
        flvServer = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        thread(isDaemon = true, name = "test-flv-emitter") {
            while (flvRunning.get() && !flvServer.isClosed) {
                val sock = try { flvServer.accept() } catch (_: Exception) { break }
                thread(isDaemon = true, name = "test-flv-conn") {
                    runCatching {
                        sock.use { s ->
                            val out = BufferedOutputStream(s.getOutputStream(), 16 * 1024)
                            out.write("HTTP/1.1 200 OK\r\nContent-Type: video/x-flv\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                            Flv.writeFileHeader(out)
                            // AVC sequence header + AAC sequence header
                            Flv.writeTag(out, FlvTag(Flv.TAG_VIDEO, 0L, byteArrayOf(0x17, 0x00, 0x00, 0x00, 0x00, 0x01, 0x64, 0x00, 0x1F)), 0L)
                            Flv.writeTag(out, FlvTag(Flv.TAG_AUDIO, 0L, byteArrayOf(0xAF.toByte(), 0x00, 0x12, 0x10)), 0L)
                            var ts = 0L
                            var frame = 0
                            while (flvRunning.get()) {
                                val isKey = (frame % 15 == 0)
                                val videoData = ByteArray(1024)
                                videoData[0] = if (isKey) 0x17 else 0x27
                                videoData[1] = 0x01
                                Flv.writeTag(out, FlvTag(Flv.TAG_VIDEO, ts, videoData), ts)
                                Flv.writeTag(out, FlvTag(Flv.TAG_AUDIO, ts, byteArrayOf(0xAF.toByte(), 0x01, 0x21, 0x00)), ts)
                                out.flush()
                                frame++
                                ts += 66L
                                Thread.sleep(20L)
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun recordsAcrossWsDisconnectSplitsAndWritesContractJsonAndAss() {
        val sessionDir = File(rootDir, "bilibili_room101/session_test").apply { mkdirs() }
        // 预先写入测试弹幕（包含复读、SC 与礼物）以验证收尾综合 .ass 导出
        val dmStore = DanmakuStore.open(sessionDir)
        dmStore.append(DanmakuItem(500L, "太强了", "观众A", 1L, DanmakuKind.CHAT))
        dmStore.append(DanmakuItem(1_000L, "太强了", "观众B", 2L, DanmakuKind.CHAT))
        dmStore.append(DanmakuItem(1_500L, "支持主播！", "大佬", 3L, DanmakuKind.SUPER_CHAT, price = 100, holdMillis = 60_000L))
        dmStore.append(
            DanmakuItem(
                2_000L,
                "火箭×1",
                "土豪",
                4L,
                DanmakuKind.GIFT,
                price = 500,
                gift = GiftMeta(
                    sourcePlatform = "bilibili",
                    giftId = 99,
                    giftName = "火箭",
                    count = 1,
                    coinType = "gold",
                    totalCoin = 500_000,
                ),
            ),
        )
        dmStore.finish()

        val wsClient = Http.client.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build()
        val statsLatch = CountDownLatch(1)
        val endedLatch = CountDownLatch(1)
        val wsRef = AtomicReference<WebSocket?>(null)
        val listener = object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val obj = JSONObject(text)
                if (obj.optString("event") == "stats") {
                    if (obj.optJSONObject("data")?.optLong("bytesTotal", 0L) ?: 0L > 0L) {
                        statsLatch.countDown()
                    }
                } else if (obj.optString("event") == "session_ended") {
                    endedLatch.countDown()
                }
            }
        }
        val base = "http://127.0.0.1:${server.port}"
        wsRef.set(
            wsClient.newWebSocket(
                Request.Builder().url("ws://127.0.0.1:${server.port}/v1/sessions/ws").header(DaemonProtocol.TOKEN_HEADER, token).build(),
                listener,
            ),
        )

        // 归一化校验：SEGMENT_NEVER (-2) 传给协议层应为 0
        assertEquals(0, DaemonProtocol.normalizeSegmentMinutesForWire(SEGMENT_NEVER))
        assertEquals(SEGMENT_NEVER, DaemonProtocol.parseSegmentMinutesFromWire(0))

        val startBody = JSONObject()
            .put("platform", PlatformId.BILIBILI.key)
            .put("roomId", "101")
            .put("sessionDir", sessionDir.absolutePath)
            .put("recordingRoot", rootDir.absolutePath)
            .put("segmentMinutes", 0) // 不切割
            .put("enableDanmakuClient", false)
            .put("filterDuplicateDanmaku", true)
            .put(
                "initialStream",
                JSONObject()
                    .put("url", "http://127.0.0.1:${flvServer.localPort}/live.flv")
                    .put("format", "FLV")
                    .put("headers", JSONObject().put("Cookie", "secret=MUST_NOT_LEAK").put("User-Agent", "Test")),
            )

        val startResp = Http.client.newCall(
            Request.Builder()
                .url("$base/v1/sessions/start")
                .header(DaemonProtocol.TOKEN_HEADER, token)
                .post(startBody.toString().toRequestBody("application/json".toMediaType()))
                .build(),
        ).execute()
        assertEquals(200, startResp.code)
        val started = JSONObject(startResp.body!!.string())
        startResp.close()
        val sessionId = started.getString("sessionId")

        assertTrue("Expected live bytes stats over WS", statsLatch.await(8, TimeUnit.SECONDS))

        // 手动切段 + 标记 detach
        val splitResp = Http.client.newCall(
            Request.Builder().url("$base/v1/sessions/$sessionId/split").header(DaemonProtocol.TOKEN_HEADER, token).post(ByteArray(0).toRequestBody()).build(),
        ).execute()
        assertEquals(200, splitResp.code)
        splitResp.close()

        val detachResp = Http.client.newCall(
            Request.Builder().url("$base/v1/sessions/$sessionId/detach").header(DaemonProtocol.TOKEN_HEADER, token).post(ByteArray(0).toRequestBody()).build(),
        ).execute()
        assertEquals(200, detachResp.code)
        detachResp.close()

        // 模拟界面关闭断开 WS，确认后台仍在录制！
        wsRef.get()?.close(1000, "ui closed")
        Thread.sleep(600L)

        val listResp = Http.client.newCall(
            Request.Builder().url("$base/v1/sessions").header(DaemonProtocol.TOKEN_HEADER, token).build(),
        ).execute()
        assertEquals(200, listResp.code)
        val list = JSONArray(listResp.body!!.string())
        listResp.close()
        assertEquals("Detached session must keep running after WS disconnect", 1, list.length())
        assertTrue(list.getJSONObject(0).getBoolean("detached"))

        // 重新连 WS 再优雅停录
        wsRef.set(
            wsClient.newWebSocket(
                Request.Builder().url("ws://127.0.0.1:${server.port}/v1/sessions/ws").header(DaemonProtocol.TOKEN_HEADER, token).build(),
                listener,
            ),
        )
        val stopResp = Http.client.newCall(
            Request.Builder().url("$base/v1/sessions/$sessionId/stop").header(DaemonProtocol.TOKEN_HEADER, token).post(ByteArray(0).toRequestBody()).build(),
        ).execute()
        assertEquals(200, stopResp.code)
        stopResp.close()

        assertTrue("Expected session_ended event", endedLatch.await(8, TimeUnit.SECONDS))

        // 校验 session.json 契约：segments[].name（绝非 file）且时长 > 0
        val metaFile = File(sessionDir, SessionMetaStore.FILE_NAME)
        assertTrue("session.json must exist", metaFile.isFile)
        val metaJson = JSONObject(metaFile.readText(Charsets.UTF_8))
        val segs = metaJson.optJSONArray("segments") ?: JSONArray()
        assertTrue("Expected >=1 segment span in session.json", segs.length() >= 1)
        val firstSeg = segs.getJSONObject(0)
        assertTrue("Segment JSON must contain 'name'", firstSeg.has("name"))
        assertFalse("Segment JSON must NOT use 'file'", firstSeg.has("file"))
        assertTrue("videoDurationMillis must be > 0", metaJson.getLong("videoDurationMillis") > 0L)

        // 校验综合 danmaku.ass 导出（复读折叠 + SC + 礼物横幅）
        val assFile = File(sessionDir, "danmaku.ass")
        assertTrue("danmaku.ass must be exported", assFile.isFile)
        val assText = assFile.readText(Charsets.UTF_8)
        assertTrue("ASS should fold repeated danmaku", assText.contains("太强了 (x2)"))
        assertTrue("ASS should contain SuperChat style/content", assText.contains("SuperChatText") && assText.contains("支持主播"))
        assertTrue("ASS should contain GiftBanner style/content", assText.contains("GiftBannerText") && assText.contains("火箭"))
        assertTrue("danmaku.xml must be exported", File(sessionDir, "danmaku.xml").isFile)
        wsRef.get()?.close(1000, "done")
    }
}
