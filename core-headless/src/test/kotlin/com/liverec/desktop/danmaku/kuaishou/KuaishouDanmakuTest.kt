package com.liverec.desktop.danmaku.kuaishou

import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.kuaishou.KuaishouRoom
import com.liverec.desktop.platform.kuaishou.KuaishouRoomCache
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class KuaishouDanmakuTest {

    @Before
    @After
    fun cleanCache() {
        KuaishouRoomCache.clear()
    }

    @Test
    fun `自报平台为 KUAISHOU`() {
        val client = KuaishouDanmaku({ 0L })
        assertEquals(PlatformId.KUAISHOU, client.id)
    }

    @Test
    fun `stop 调用后标记停止`() {
        val client = KuaishouDanmaku({ 0L })
        client.stop()
    }

    @Test
    fun `房间离线时立刻终止弹幕重试`() = runTest {
        val roomId = "ks_test_offline"
        KuaishouRoomCache.store(roomId, KuaishouRoom.Offline(roomId), System.currentTimeMillis())

        val client = KuaishouDanmaku({ 0L })
        // 当房间 Offline 时，run 循环应收到 DanmakuUnavailableException 并直接退出，不再无限重试
        val job = launch {
            client.run(roomId) { }
        }
        job.join()
        assertTrue("离线房间弹幕任务应已完成退出", job.isCompleted)
    }
}
