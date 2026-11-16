package com.liverec.desktop.monitor

import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.platform.LivePlatform
import com.liverec.desktop.platform.LiveState
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.QualityOption
import com.liverec.desktop.platform.RoomInfo
import com.liverec.desktop.platform.StreamInfo
import com.liverec.desktop.recorder.SessionSummary
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class RoomDirectoryTest {

    private val testKey = "bilibili:999888777"

    @After
    fun cleanup() {
        RoomDirectory.forget(testKey)
    }

    private fun fakePlatform(calls: AtomicInteger, roomInfoResult: RoomInfo?): LivePlatform =
        object : LivePlatform {
            override val id = PlatformId.BILIBILI
            override val qualityOptions = emptyList<QualityOption>()
            override suspend fun normalizeRoomId(input: String) = input
            override suspend fun checkLive(roomId: String) = LiveState.Offline
            override suspend fun resolveStream(roomId: String, quality: Int?): StreamInfo =
                error("not used")
            override suspend fun roomInfo(roomId: String): RoomInfo? {
                calls.incrementAndGet()
                return roomInfoResult
            }
        }

    @Test
    fun `seeded entry triggers single resolve even when avatarUrl remains null`() = runBlocking {
        RoomDirectory.forget(testKey)
        val now = 1_750_000_000_000L
        RoomDirectory.seedFrom(
            listOf(
                SessionSummary(
                    dir = File("dummy"),
                    platformKey = "bilibili",
                    roomId = "999888777",
                    startedAtMillis = now,
                    lastModifiedMillis = now,
                    segmentCount = 1,
                    totalBytes = 100L,
                    occupiedBytes = 100L,
                    meta = SessionMeta(
                        platform = PlatformId.BILIBILI,
                        roomId = "999888777",
                        startedAtMillis = now,
                        roomTitle = "本地标题",
                        anchorName = "本地主播",
                    ),
                )
            ),
            nowMillis = now,
        )

        val seeded = RoomDirectory.get(testKey, nowMillis = now)
        assertTrue(seeded != null && !seeded.fromNetwork)

        val networkCalls = AtomicInteger(0)
        val fake = fakePlatform(
            networkCalls,
            RoomInfo(title = "无头像直播间", anchorName = "测试主播", avatarUrl = null),
        )

        val first = RoomDirectory.resolve(
            platformKey = "bilibili",
            roomId = "999888777",
            platformOf = { fake },
            nowMillis = now + 1000L,
        )
        assertEquals(1, networkCalls.get())
        assertEquals("无头像直播间", first?.title)
        assertTrue(first?.fromNetwork == true)

        // 第二次在 TTL 内应命中缓存，不能因为 avatarUrl 为空而无限打网
        val second = RoomDirectory.resolve(
            platformKey = "bilibili",
            roomId = "999888777",
            platformOf = { fake },
            nowMillis = now + 2000L,
        )
        assertEquals(1, networkCalls.get())
        assertEquals("测试主播", second?.anchorName)

        // forget 清理条目和锁后，应重新查网
        RoomDirectory.forget(testKey)
        assertNull(RoomDirectory.get(testKey, nowMillis = now + 3000L))
        RoomDirectory.resolve(
            platformKey = "bilibili",
            roomId = "999888777",
            platformOf = { fake },
            nowMillis = now + 3000L,
        )
        assertEquals(2, networkCalls.get())
    }
}
