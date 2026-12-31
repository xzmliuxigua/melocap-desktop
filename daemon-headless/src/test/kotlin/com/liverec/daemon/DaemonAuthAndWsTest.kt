package com.liverec.daemon

import com.liverec.desktop.core.Http
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class DaemonAuthAndWsTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val token = DaemonStateFile.generateToken()
    private lateinit var sessionManager: DaemonSessionManager
    private lateinit var monitorService: DaemonMonitorService
    private lateinit var server: DaemonHttpServer
    private lateinit var wsClient: OkHttpClient

    @Before
    fun setUp() {
        val root = temp.newFolder("recordings")
        val ref = AtomicReference<DaemonHttpServer?>()
        sessionManager = DaemonSessionManager(defaultRecordingRoot = root, eventSink = { ev -> ref.get()?.broadcastEvent(ev) })
        monitorService = DaemonMonitorService(sessionManager, { }, temp.newFile("daemon-monitor.json"))
        server = DaemonHttpServer(token, sessionManager, monitorService, { })
        ref.set(server)
        server.start()
        wsClient = Http.client.newBuilder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(15, TimeUnit.SECONDS)
            .build()
    }

    @After
    fun tearDown() {
        server.close()
        monitorService.shutdown()
        kotlinx.coroutines.runBlocking { sessionManager.shutdownAllAndJoin(3_000L) }
    }

    @Test
    fun rejectsMissingAndWrongTokenOnHttpAndWs() {
        val base = "http://127.0.0.1:${server.port}"
        for (path in listOf("/health", "/v1/sessions", "/v1/monitor/config", "/v1/monitor/status")) {
            val noToken = wsClient.newCall(Request.Builder().url("$base$path").build()).execute()
            assertEquals("Expected 401 without token on $path", 401, noToken.code)
            noToken.close()

            val badToken = wsClient.newCall(
                Request.Builder().url("$base$path").header(DaemonProtocol.TOKEN_HEADER, "wrong-token").build(),
            ).execute()
            assertEquals("Expected 401 with bad token on $path", 401, badToken.code)
            badToken.close()
        }

        val okResp = wsClient.newCall(
            Request.Builder().url("$base/health").header(DaemonProtocol.TOKEN_HEADER, token).build(),
        ).execute()
        assertEquals(200, okResp.code)
        val json = JSONObject(okResp.body!!.string())
        okResp.close()
        assertTrue(json.getBoolean("ok"))
        assertEquals(DaemonState.PROTOCOL_VERSION, json.getInt("protocolVersion"))

        val wsRejected = CountDownLatch(1)
        val wsStatus = AtomicReference<Int?>(null)
        wsClient.newWebSocket(
            Request.Builder().url("ws://127.0.0.1:${server.port}/v1/sessions/ws").build(),
            object : WebSocketListener() {
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    wsStatus.set(response?.code)
                    wsRejected.countDown()
                }
            },
        )
        assertTrue(wsRejected.await(5, TimeUnit.SECONDS))
        assertEquals(401, wsStatus.get())
    }

    @Test
    fun webSocketReceivesSnapshotAndPong() {
        val snapshotLatch = CountDownLatch(1)
        val pongLatch = CountDownLatch(1)
        val snapshotRef = AtomicReference<JSONObject?>(null)

        val ws = wsClient.newWebSocket(
            Request.Builder()
                .url("ws://127.0.0.1:${server.port}/v1/sessions/ws")
                .header(DaemonProtocol.TOKEN_HEADER, token)
                .build(),
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val obj = JSONObject(text)
                    when (obj.optString("event")) {
                        "snapshot" -> {
                            snapshotRef.set(obj)
                            snapshotLatch.countDown()
                        }
                        "pong" -> pongLatch.countDown()
                    }
                }
            },
        )

        assertTrue("Expected initial snapshot over WS", snapshotLatch.await(5, TimeUnit.SECONDS))
        assertNotNull(snapshotRef.get()?.optJSONArray("sessions"))
        assertTrue(ws.send("""{"cmd":"ping"}"""))
        assertTrue("Expected pong response over WS", pongLatch.await(5, TimeUnit.SECONDS))
        ws.close(1000, "done")
    }

    @Test
    fun stateFileWritesAtomicallyAndRespectsOwnershipOnRemove() {
        val stateFile = temp.newFile("daemon.json")
        val state = DaemonState("127.0.0.1", 12345, 9999L, token, System.currentTimeMillis())
        DaemonStateFile.writeAtomic(stateFile, state)
        val parsed = DaemonState.fromJson(stateFile.readText(Charsets.UTF_8))
        assertEquals(state, parsed)

        // 错误的 token 或 pid 不得删除文件
        DaemonStateFile.removeIfOwned(stateFile, 1111L, token)
        assertTrue(stateFile.isFile)
        DaemonStateFile.removeIfOwned(stateFile, 9999L, "other-token-0123456789")
        assertTrue(stateFile.isFile)

        // 匹配时安全删除
        DaemonStateFile.removeIfOwned(stateFile, 9999L, token)
        assertFalse(stateFile.exists())
    }
}
