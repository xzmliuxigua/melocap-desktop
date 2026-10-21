package com.liverec.desktop

import com.liverec.desktop.core.AppLog
import com.liverec.desktop.data.Credentials
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.RecordingController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class IntegrationSmokeTest {

    @Test
    fun testCoreInitializationAndLifecycle() {
        // 1. 初始化凭据与监控核心
        Credentials.init()
        MonitorHost.init()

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
    }
}
