package com.liverec.desktop.data

import com.liverec.desktop.platform.PlatformId
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MonitorStoreAndCredentialsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `MonitorStore handles concurrent updateConfig and mergeIn without losing updates`() = runBlocking {
        val dir = tempFolder.newFolder("monitor_store")
        val file = File(dir, "config.json")
        val store = MonitorStore(file)

        val workerCount = 12
        val pool = Executors.newFixedThreadPool(workerCount)
        val ready = CountDownLatch(workerCount)
        val go = CountDownLatch(1)

        val futures = (1..workerCount).map { idx ->
            pool.submit {
                ready.countDown()
                go.await()
                store.mergeIn(
                    listOf(
                        Streamer(
                            id = "s_$idx",
                            platform = PlatformId.BILIBILI,
                            roomInput = "${10000 + idx}",
                            roomId = "${10000 + idx}",
                            displayName = "主播$idx",
                        )
                    )
                )
                store.updateConfig { cfg -> cfg.copy(pollIntervalSeconds = 120 + idx) }
            }
        }
        ready.await(5, TimeUnit.SECONDS)
        go.countDown()
        futures.forEach { it.get(10, TimeUnit.SECONDS) }
        pool.shutdown()

        store.flush()
        val reloaded = MonitorStore(file)
        assertEquals(workerCount, reloaded.streamers.value.size)
        assertTrue(reloaded.config.value.pollIntervalSeconds in 121..(120 + workerCount))
    }

    @Test
    fun `CredentialStore clears in-memory secrets when reloading corrupt file`() {
        val dir = tempFolder.newFolder("creds")
        val file = File(dir, "credentials.json")
        val store = CredentialStore(file)
        store.set(PlatformId.BILIBILI, "SESSDATA=secret_cookie")
        store.setAiKey("sk-secret-default")
        store.setAiKeyFor("p1", "sk-secret-profile")

        assertEquals("SESSDATA=secret_cookie", store.cookieFor(PlatformId.BILIBILI))
        assertEquals("sk-secret-default", store.aiKey())
        assertEquals("sk-secret-profile", store.aiKeyFor("p1"))

        file.writeText("{broken-json", Charsets.UTF_8)
        store.load()

        assertNull(store.cookieFor(PlatformId.BILIBILI))
        assertNull(store.aiKey())
        assertNull(store.aiKeyFor("p1"))
    }

    @Test
    fun `ConfigCodec defaults monitoringEnabled to true when missing from JSON`() {
        val decoded = ConfigCodec.decodeConfig(JSONObject())
        assertTrue(decoded.monitoringEnabled)
    }

    @Test
    fun `ConfigTransfer parse validates kind and supported version`() {
        val base = ConfigTransfer.export(
            config = MonitorConfig(segmentMinutes = 45),
            streamers = listOf(
                Streamer(
                    id = "s1",
                    platform = PlatformId.BILIBILI,
                    roomInput = "21452505",
                    roomId = "21452505",
                )
            ),
            nowMillis = 1_700_000_000_000L,
        )
        assertNotNull(ConfigTransfer.parse(base))

        val wrongKind = JSONObject(base).put("kind", "other-app").toString()
        assertNull(ConfigTransfer.parse(wrongKind))

        val futureVersion = JSONObject(base).put("version", 999).toString()
        assertNull(ConfigTransfer.parse(futureVersion))

        val zeroVersion = JSONObject(base).put("version", 0).toString()
        assertNull(ConfigTransfer.parse(zeroVersion))
    }

    @Test
    fun `applyImportedConfig applies shared settings while preserving desktop-only paths`() {
        val local = MonitorConfig(
            recordingRootPath = """D:\MyRecordings""",
            ffmpegPath = """D:\Tools\ffmpeg.exe""",
            customPlayerPath = """D:\Players\PotPlayerMini64.exe""",
            minimizeToTrayOnClose = false,
            segmentMinutes = 30,
            pollIntervalSeconds = 60,
        )
        val exported = ConfigTransfer.export(
            config = MonitorConfig(
                recordingRootPath = "/storage/emulated/0/LiveRec",
                ffmpegPath = "ffmpeg",
                customPlayerPath = "",
                minimizeToTrayOnClose = true,
                segmentMinutes = 90,
                pollIntervalSeconds = 180,
                recordDanmaku = false,
            ),
            streamers = emptyList(),
            nowMillis = 1_700_000_000_000L,
        )
        val parsed = ConfigTransfer.parse(exported)!!
        val merged = ConfigTransfer.applyImportedConfig(local, parsed)

        assertEquals("""D:\MyRecordings""", merged.recordingRootPath)
        assertEquals("""D:\Tools\ffmpeg.exe""", merged.ffmpegPath)
        assertEquals("""D:\Players\PotPlayerMini64.exe""", merged.customPlayerPath)
        assertFalse(merged.minimizeToTrayOnClose)
        assertEquals(90, merged.segmentMinutes)
        assertEquals(180, merged.pollIntervalSeconds)
        assertFalse(merged.recordDanmaku)
    }

    @Test
    fun `MonitorStore skips identical updateConfig and coalesces high-frequency writes`() = runBlocking {
        val dir = tempFolder.newFolder("monitor_coalesce")
        val file = File(dir, "monitor.json")
        val store = MonitorStore(file)

        // 清洗后无变化的 updateConfig 直接 no-op，不触发落盘
        store.updateConfig { it }
        store.updateConfig(store.config.value)
        kotlinx.coroutines.delay(50L)
        assertEquals(0, store.diskWriteCount.get())
        assertFalse(file.exists())

        // 高频滑块式连续修改：领先一次 + 250ms 窗口折叠为单次尾随写盘
        for (sec in 31..60) {
            store.updateConfig { it.copy(pollIntervalSeconds = sec) }
        }
        // 等尾随窗口完成落盘
        var waited = 0L
        while (waited < 2_000L && (!file.exists() || MonitorStore(file).config.value.pollIntervalSeconds != 60)) {
            kotlinx.coroutines.delay(40L)
            waited += 40L
        }
        val writes = store.diskWriteCount.get()
        assertTrue("30 次高频修改应合批为 1~2 次落盘，实际=$writes", writes in 1..2)
        assertEquals(60, MonitorStore(file).config.value.pollIntervalSeconds)
    }

    @Test
    fun `MonitorStore retries failed disk write on flush without advancing persistedGeneration`() = runBlocking {
        val dir = tempFolder.newFolder("monitor_retry")
        val targetAsDir = File(dir, "monitor.json").apply { mkdirs() }
        // 写入目标被同名目录占住，AtomicFiles 写盘必然失败
        val store = MonitorStore(targetAsDir)
        // 构造时发现损坏/无法读取会尝试改名 .bad，这里重新制造占坑目录阻塞后续写盘
        if (!targetAsDir.exists()) targetAsDir.mkdirs()
        File(targetAsDir, "blocker").writeText("lock")

        store.updateConfig { it.copy(pollIntervalSeconds = 77) }
        kotlinx.coroutines.delay(100L)
        assertEquals("写盘失败不应计数为已持久化", 0, store.diskWriteCount.get())

        // 解除阻塞后调用 flush() 必须重试并真正落盘
        assertTrue(targetAsDir.deleteRecursively())
        store.flush()
        assertEquals(1, store.diskWriteCount.get())
        assertEquals(77, MonitorStore(targetAsDir).config.value.pollIntervalSeconds)
    }
}
