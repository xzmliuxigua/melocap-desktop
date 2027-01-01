package com.liverec.daemon

import com.liverec.desktop.core.Http
import com.sun.jna.Native
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class DaemonTrayControlTest {

    @get:Rule
    val temp = TemporaryFolder()

    private class FakeTrayController : DaemonTrayController {
        val visibleFlag = AtomicBoolean(false)
        val lastLanguage = AtomicReference<String?>(null)
        override val isVisible: Boolean get() = visibleFlag.get()
        override fun show(language: String?) {
            lastLanguage.set(language)
            visibleFlag.set(true)
        }
        override fun hide() {
            visibleFlag.set(false)
        }
        override fun refreshStatus() = Unit
        override fun close() {
            visibleFlag.set(false)
        }
    }

    private val token = DaemonStateFile.generateToken()
    private lateinit var rootDir: File
    private lateinit var sessionManager: DaemonSessionManager
    private lateinit var monitorService: DaemonMonitorService
    private lateinit var fakeTray: FakeTrayController
    private lateinit var server: DaemonHttpServer

    @Before
    fun setUp() {
        rootDir = temp.newFolder("recordings")
        fakeTray = FakeTrayController()
        val ref = AtomicReference<DaemonHttpServer?>()
        sessionManager = DaemonSessionManager(defaultRecordingRoot = rootDir, eventSink = { ev -> ref.get()?.broadcastEvent(ev) })
        monitorService = DaemonMonitorService(sessionManager, { }, temp.newFile("daemon-monitor.json"))
        server = DaemonHttpServer(
            token = token,
            sessionManager = sessionManager,
            monitorService = monitorService,
            onShutdownRequested = { },
            trayController = fakeTray,
        )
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
    fun trayEndpointsRequireAuthAndToggleVisibility() {
        val base = "http://127.0.0.1:${server.port}"

        // 未携带 token 必须返回 401
        Http.client.newCall(
            Request.Builder()
                .url("$base/v1/tray/show")
                .post(ByteArray(0).toRequestBody(null))
                .build(),
        ).execute().use { resp ->
            assertEquals(401, resp.code)
        }
        assertFalse(fakeTray.isVisible)

        // 携带 token 显示托盘并透传语言
        val showBody = JSONObject().put("language", "en").toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        Http.client.newCall(
            Request.Builder()
                .url("$base/v1/tray/show")
                .header(DaemonProtocol.TOKEN_HEADER, token)
                .post(showBody)
                .build(),
        ).execute().use { resp ->
            assertEquals(200, resp.code)
            val json = JSONObject(resp.body!!.string())
            assertTrue(json.getBoolean("visible"))
        }
        assertTrue(fakeTray.isVisible)
        assertEquals("en", fakeTray.lastLanguage.get())

        // 隐藏托盘
        Http.client.newCall(
            Request.Builder()
                .url("$base/v1/tray/hide")
                .header(DaemonProtocol.TOKEN_HEADER, token)
                .post(ByteArray(0).toRequestBody(null))
                .build(),
        ).execute().use { resp ->
            assertEquals(200, resp.code)
            val json = JSONObject(resp.body!!.string())
            assertFalse(json.getBoolean("visible"))
        }
        assertFalse(fakeTray.isVisible)
    }

    @Test
    fun win32StructSizesMatchWindowsAbi() {
        val nid = WinNotifyIconDataW()
        val wc = WinWndClassExW()
        val msg = WinMsg()
        if (Native.POINTER_SIZE == 8) {
            assertEquals(976, nid.size())
            assertEquals(80, wc.size())
            assertEquals(48, msg.size())
        } else {
            assertEquals(956, nid.size())
            assertEquals(48, wc.size())
            assertEquals(28, msg.size())
        }

        // tooltip 必须安全截断在 127 字符内并保留 NUL 终止符
        val longText = "西".repeat(200)
        nid.setTooltip(longText)
        assertEquals('\u0000', nid.szTip[127])
        assertEquals('西', nid.szTip[126])
    }

    @Test
    fun formatsTrayTextsAndResolvesLaunchFallback() {
        val both = DaemonTraySnapshot(activeRecordings = 2, monitorRunning = true, monitoredRooms = 5)
        assertTrue(DaemonWin32Tray.formatTooltip(both, "zh").contains("2 路"))
        assertTrue(DaemonWin32Tray.formatTooltip(both, "zh").contains("5 人"))
        assertTrue(DaemonWin32Tray.formatExitLabel(both, "zh").contains("2 路录制"))
        assertTrue(DaemonWin32Tray.formatTooltip(both, "en").contains("Recording 2"))

        val watchOnly = DaemonTraySnapshot(activeRecordings = 0, monitorRunning = true, monitoredRooms = 2)
        assertTrue(DaemonWin32Tray.formatTooltip(watchOnly, "zh").contains("盯 2 人"))
        assertEquals("彻底退出程序", DaemonWin32Tray.formatExitLabel(watchOnly, "zh"))

        val fakeJava = temp.newFile("javaw.exe")
        val missingJar = File(temp.root, "deleted-runtime.jar")
        val fallbackJar = temp.newFile("MeloCap-windows-x64-2.0.jar")
        val spec = DaemonUiLaunchSpec(
            command = listOf(fakeJava.absolutePath, "-jar", missingJar.absolutePath),
            fallbackCommand = listOf(fakeJava.absolutePath, "-jar", fallbackJar.absolutePath),
            workDir = temp.root.absolutePath,
        )
        val roundTripped = DaemonUiLaunchSpec.fromJsonText(spec.toJson().toString())
        assertNotNull(roundTripped)
        val resolved = DaemonWin32Tray.resolveLaunchCommand(roundTripped!!)
        assertEquals(spec.fallbackCommand, resolved)

        val broken = DaemonUiLaunchSpec(command = listOf(File(temp.root, "no-such.exe").absolutePath))
        assertNull(DaemonWin32Tray.resolveLaunchCommand(broken))
    }
}
