package com.liverec.desktop

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.Credentials
import com.liverec.desktop.data.MonitorStore
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.recorder.RecordingStorage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID

class IntegrationSmokeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun testCoreInitializationAndLifecycle() {
        val prevRoot = RecordingStorage.customRootDirectoryForTest()
        val isolatedDir = tempFolder.newFolder("smoke_isolated")
        val recDir = File(isolatedDir, "recordings").apply { mkdirs() }
        val credsFile = File(isolatedDir, "credentials.json")
        val roomDirFile = File(isolatedDir, "room_directory.json")
        val isolatedStore = MonitorStore(File(isolatedDir, "monitor.json"))
        isolatedStore.updateConfig { it.copy(recordingRootPath = recDir.absolutePath) }
        runBlocking { isolatedStore.flush() }

        RecordingStorage.setRootDirectory(recDir)
        try {
            // 1. 初始化凭据与监控核心（隔离临时目录，不触碰本机 ~/.liverec/）
            Credentials.initForTest(credsFile)
            MonitorHost.initWithStoreForTest(isolatedStore, directoryStoreFile = roomDirFile)

            assertNotNull(MonitorHost.streamers.value)
            assertNotNull(MonitorHost.config.value)

            // 2. 模拟添加主播并验证状态更新
            val testStreamer = Streamer(
                id = UUID.randomUUID().toString(),
                platform = PlatformId.BILIBILI,
                roomInput = "21452505",
                roomId = "21452505",
                displayName = "单元测试主播",
                autoRecord = false,
            )

            MonitorHost.addStreamer(testStreamer)
            val currentStreamers = MonitorHost.streamers.value
            assertTrue("Streamer should be in the monitor list", currentStreamers.any { it.id == testStreamer.id })

            // 3. 校验日志与可观测性
            AppLog.i("SmokeTest", "集成冒烟自测日志流水")
            assertTrue(AppLog.lines.value.isNotEmpty())

            // 4. 清理测试主播
            MonitorHost.removeStreamer(testStreamer.id)
            assertTrue("Streamer should be removed", MonitorHost.streamers.value.none { it.id == testStreamer.id })

            // 5. 校验录制控制器状态
            assertEquals(0, RecordingController.activeCount)
        } finally {
            MonitorHost.resetForTest()
            RoomDirectory.resetForTest()
            Credentials.resetForTest()
            RecordingStorage.setRootDirectoryForTest(prevRoot)
        }
    }
}
