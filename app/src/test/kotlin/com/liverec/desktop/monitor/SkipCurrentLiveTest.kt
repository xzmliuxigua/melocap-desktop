package com.liverec.desktop.monitor

import com.liverec.desktop.data.ConfigTransfer
import com.liverec.desktop.data.LiveTriggerMode
import com.liverec.desktop.data.MonitorStore
import com.liverec.desktop.data.SkippedLiveSession
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.platform.LivePlatform
import com.liverec.desktop.platform.LiveState
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.QualityOption
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@OptIn(ExperimentalCoroutinesApi::class)
class SkipCurrentLiveTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun fakePlatform(
        stateRef: AtomicReference<LiveState>,
        platformId: PlatformId = PlatformId.BILIBILI,
    ): LivePlatform = object : LivePlatform {
        override val id = platformId
        override val qualityOptions = emptyList<QualityOption>()
        override suspend fun normalizeRoomId(input: String) = input
        override suspend fun checkLive(roomId: String): LiveState = stateRef.get()
        override suspend fun resolveStream(roomId: String, quality: Int?) = error("unused")
    }

    @Test
    fun `skipping active recording preserves FULL_RECORD avoids BACKOFF and blocks restart on same broadcast`() = runTest {
        val store = MonitorStore(File(tempFolder.newFolder(), "skip_active.json"))
        store.updateConfig { it.copy(pollIntervalSeconds = 10) }
        val streamer = Streamer("s1", PlatformId.DOUYIN, "1001", "1001", displayName = "主播A", liveMode = LiveTriggerMode.FULL_RECORD)
        store.upsert(streamer)

        val liveState = AtomicReference<LiveState>(LiveState.Living(liveSessionId = "live_session_1"))
        val starts = AtomicInteger(0)
        val firstStop = CompletableDeferred<Unit>()
        val driver = object : RecordingDriver {
            @Volatile var recording = false
            override val activeCount: Int get() = if (recording) 1 else 0
            override fun isRecording(sessionKey: String): Boolean = recording
            override val canRecord: Boolean = true
            override suspend fun record(streamer: Streamer) {
                starts.incrementAndGet()
                recording = true
                try {
                    firstStop.await()
                } finally {
                    recording = false
                }
            }
            override fun stop(sessionKey: String) {
                firstStop.complete(Unit)
            }
        }

        val engine = MonitorEngine(store, driver, { fakePlatform(liveState, PlatformId.DOUYIN) }, { testScheduler.currentTime })
        val job = launch { engine.run() }
        try {
            runCurrent()
            assertEquals(1, starts.get())
            assertEquals(MonitorPhase.RECORDING, engine.status("s1").phase)
            assertEquals("live_session_1", engine.status("s1").liveSessionId)

            // 用户在开录 2s 后（< MIN_SESSION_MILLIS = 20s）跳过本场
            advanceTimeBy(2_000L)
            runCurrent()
            store.skipCurrentLive(
                "s1",
                SkippedLiveSession(
                    skippedAtMillis = testScheduler.currentTime,
                    liveSessionId = engine.status("s1").liveSessionId,
                ),
            )
            engine.markSkipped("s1")
            driver.stop(streamer.sessionKey)
            runCurrent()

            assertEquals("不能把自动录制改成仅提醒", LiveTriggerMode.FULL_RECORD, store.find("s1")?.liveMode)
            assertEquals("短时跳过不能进入退避状态", MonitorPhase.SKIPPED, engine.status("s1").phase)

            // 继续轮询同一场直播，绝不重新开录
            advanceTimeBy(120_000L)
            runCurrent()
            assertEquals(1, starts.get())
            assertEquals(MonitorPhase.SKIPPED, engine.status("s1").phase)
            assertTrue(store.isSkippedLive("s1"))
        } finally {
            job.cancel()
        }
    }

    @Test
    fun `skipping during suspended checkLive does not start recording when checkLive finishes`() = runTest {
        val store = MonitorStore(File(tempFolder.newFolder(), "skip_check.json"))
        val streamer = Streamer("s1", PlatformId.BILIBILI, "200", "200", liveMode = LiveTriggerMode.FULL_RECORD)
        store.upsert(streamer)

        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val starts = AtomicInteger(0)
        val platform = object : LivePlatform {
            override val id = PlatformId.BILIBILI
            override val qualityOptions = emptyList<QualityOption>()
            override suspend fun normalizeRoomId(input: String) = input
            override suspend fun checkLive(roomId: String): LiveState {
                entered.complete(Unit)
                release.await()
                return LiveState.Living(liveStartAtMillis = 1_700_000_000_000L)
            }
            override suspend fun resolveStream(roomId: String, quality: Int?) = error("unused")
        }
        val driver = object : RecordingDriver {
            override val activeCount = 0
            override fun isRecording(sessionKey: String) = false
            override val canRecord = true
            override suspend fun record(streamer: Streamer) {
                starts.incrementAndGet()
                awaitCancellation()
            }
            override fun stop(sessionKey: String) = Unit
        }

        val engine = MonitorEngine(store, driver, { platform }, { testScheduler.currentTime })
        val job = launch { engine.run() }
        try {
            runCurrent()
            entered.await()
            store.skipCurrentLive("s1", SkippedLiveSession(skippedAtMillis = testScheduler.currentTime, liveStartAtMillis = 1_700_000_000_000L))
            release.complete(Unit)
            advanceTimeBy(100L)
            runCurrent()

            assertEquals(0, starts.get())
            assertEquals(MonitorPhase.SKIPPED, engine.status("s1").phase)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun `changed liveSessionId or liveStartAtMillis immediately clears skip and resumes auto recording`() = runTest {
        val store = MonitorStore(File(tempFolder.newFolder(), "skip_new_session.json"))
        store.updateConfig { it.copy(pollIntervalSeconds = 10) }
        val streamer = Streamer("s1", PlatformId.KUAISHOU, "ks1", "ks1", liveMode = LiveTriggerMode.FULL_RECORD)
        store.upsert(streamer)
        store.skipCurrentLive(
            "s1",
            SkippedLiveSession(skippedAtMillis = 1_000L, liveSessionId = "stream_old"),
        )

        val liveState = AtomicReference<LiveState>(LiveState.Living(liveSessionId = "stream_old"))
        val starts = AtomicInteger(0)
        val driver = object : RecordingDriver {
            override val activeCount = 0
            override fun isRecording(sessionKey: String) = false
            override val canRecord = true
            override suspend fun record(streamer: Streamer) {
                starts.incrementAndGet()
                awaitCancellation()
            }
            override fun stop(sessionKey: String) = Unit
        }

        val engine = MonitorEngine(store, driver, { fakePlatform(liveState, PlatformId.KUAISHOU) }, { testScheduler.currentTime })
        val job = launch { engine.run() }
        try {
            runCurrent()
            assertEquals(0, starts.get())
            assertEquals(MonitorPhase.SKIPPED, engine.status("s1").phase)

            // 切换到新场次 ID，无需先检测到下播即自动恢复开录
            liveState.set(LiveState.Living(liveSessionId = "stream_new"))
            advanceTimeBy(15_000L)
            runCurrent()

            assertEquals(1, starts.get())
            assertFalse(store.isSkippedLive("s1"))
            assertEquals(MonitorPhase.RECORDING, engine.status("s1").phase)
        } finally {
            job.cancel()
        }

        // 同时验证仅依靠开播时间 liveStartAtMillis 变化也会立即解除跳过
        assertTrue(
            MonitorEngine.isNewLiveSession(
                SkippedLiveSession(skippedAtMillis = 1_000L, liveStartAtMillis = 1_700_000_000_000L),
                liveStartAtMillis = 1_700_000_060_000L,
                liveSessionId = null,
                nowMillis = 2_000L,
            ),
        )
        assertFalse(
            MonitorEngine.isNewLiveSession(
                SkippedLiveSession(skippedAtMillis = 1_000L, liveStartAtMillis = 1_700_000_000_000L),
                liveStartAtMillis = 1_700_000_001_000L,
                liveSessionId = null,
                nowMillis = 2_000L,
            ),
        )
    }

    @Test
    fun `offline anti-flap waits past cache TTL and failures never clear skip`() = runTest {
        val store = MonitorStore(File(tempFolder.newFolder(), "skip_offline.json"))
        store.updateConfig { it.copy(pollIntervalSeconds = 10) }
        val streamer = Streamer("s1", PlatformId.CHANNELS, "ch1", "ch1", liveMode = LiveTriggerMode.FULL_RECORD)
        store.upsert(streamer)
        store.skipCurrentLive("s1", SkippedLiveSession(skippedAtMillis = 1_000L))

        val liveState = AtomicReference<LiveState>(LiveState.Failure("临时网络抖动"))
        val starts = AtomicInteger(0)
        val driver = object : RecordingDriver {
            override val activeCount = 0
            override fun isRecording(sessionKey: String) = false
            override val canRecord = true
            override suspend fun record(streamer: Streamer) {
                starts.incrementAndGet()
                awaitCancellation()
            }
            override fun stop(sessionKey: String) = Unit
        }

        val engine = MonitorEngine(store, driver, { fakePlatform(liveState, PlatformId.CHANNELS) }, { testScheduler.currentTime })
        val job = launch { engine.run() }
        try {
            runCurrent()
            // Failure 与 RateLimited 绝不解除跳过
            assertTrue(store.isSkippedLive("s1"))
            liveState.set(LiveState.RateLimited(10_000L))
            advanceTimeBy(15_000L)
            runCurrent()
            assertTrue(store.isSkippedLive("s1"))

            // 短暂一次 Offline 后恢复 Living，不误解除跳过（防闪断与 60s 缓存误判）
            liveState.set(LiveState.Offline)
            advanceTimeBy(15_000L)
            runCurrent()
            assertTrue(store.isSkippedLive("s1"))
            assertEquals(MonitorPhase.SKIPPED, engine.status("s1").phase)

            liveState.set(LiveState.Living())
            advanceTimeBy(15_000L)
            runCurrent()
            assertTrue("短暂下播后恢复直播不能解除跳过", store.isSkippedLive("s1"))
            assertEquals(0L, store.skippedSession("s1")?.offlineSinceMillis)
            assertEquals(0, starts.get())

            // 持续 Offline 超过 OFFLINE_CONFIRM_MILLIS (75s) 后解除跳过
            liveState.set(LiveState.Offline)
            advanceTimeBy(MonitorEngine.OFFLINE_CONFIRM_MILLIS + 30_000L)
            runCurrent()
            assertFalse("持续确认下播后应解除跳过", store.isSkippedLive("s1"))

            // 随后重新开播自动恢复录制
            liveState.set(LiveState.Living())
            advanceTimeBy(15_000L)
            runCurrent()
            assertEquals(1, starts.get())
            assertEquals(MonitorPhase.RECORDING, engine.status("s1").phase)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun `skip state persists across reload excludes ConfigTransfer and clears on mode change or remove`() = runBlocking {
        val file = File(tempFolder.newFolder(), "monitor_skip.json")
        val store1 = MonitorStore(file)
        val streamer = Streamer("s1", PlatformId.BILIBILI, "300", "300", liveMode = LiveTriggerMode.FULL_RECORD, segmentMinutes = 30)
        store1.upsert(streamer)
        store1.skipCurrentLive(
            "s1",
            SkippedLiveSession(skippedAtMillis = 12_345L, liveStartAtMillis = 12_000L, liveSessionId = "sid_1"),
        )
        // 修改不相关的分段设置不能清除本场跳过
        store1.upsert(streamer.copy(segmentMinutes = 100))
        assertTrue(store1.isSkippedLive("s1"))
        store1.flush()

        // 修改 roomId 或 platform 必须清除旧房间的跳过状态，避免新房间被误跳过
        store1.upsert(streamer.copy(roomId = "301"))
        assertFalse(store1.isSkippedLive("s1"))
        store1.upsert(streamer.copy(roomId = "300"))
        store1.skipCurrentLive(
            "s1",
            SkippedLiveSession(skippedAtMillis = 12_345L, liveStartAtMillis = 12_000L, liveSessionId = "sid_1"),
        )
        store1.upsert(streamer.copy(platform = PlatformId.DOUYU))
        assertFalse(store1.isSkippedLive("s1"))
        store1.upsert(streamer)
        store1.skipCurrentLive(
            "s1",
            SkippedLiveSession(skippedAtMillis = 12_345L, liveStartAtMillis = 12_000L, liveSessionId = "sid_1"),
        )
        store1.flush()

        // 重载后依然保留
        val store2 = MonitorStore(file)
        val reloaded = store2.skippedSession("s1")
        assertNotNull(reloaded)
        assertEquals(12_345L, reloaded!!.skippedAtMillis)
        assertEquals(12_000L, reloaded.liveStartAtMillis)
        assertEquals("sid_1", reloaded.liveSessionId)

        // 跨端 ConfigTransfer 导出不能包含 skippedSessions
        val exported = ConfigTransfer.export(store2.config.value, store2.streamers.value, nowMillis = 20_000L)
        assertFalse(exported.contains("skippedSessions"))
        assertFalse(exported.contains("sid_1"))

        // 切换开播模式立即清除跳过
        store2.setLiveMode("s1", LiveTriggerMode.INSTANT_REPLAY)
        assertNull(store2.skippedSession("s1"))

        // 删除主播同样清除跳过
        store2.skipCurrentLive("s1", SkippedLiveSession(skippedAtMillis = 99_999L))
        store2.remove("s1")
        assertNull(store2.skippedSession("s1"))
    }

    @Test
    fun `manual cancel skip resumes recording on the current broadcast immediately`() = runTest {
        val store = MonitorStore(File(tempFolder.newFolder(), "skip_cancel.json"))
        store.updateConfig { it.copy(pollIntervalSeconds = 60) }
        val streamer = Streamer("s1", PlatformId.DOUYIN, "500", "500", liveMode = LiveTriggerMode.FULL_RECORD)
        store.upsert(streamer)
        store.skipCurrentLive("s1", SkippedLiveSession(skippedAtMillis = 1_000L, liveSessionId = "same_live"))

        val liveState = AtomicReference<LiveState>(LiveState.Living(liveSessionId = "same_live"))
        val starts = AtomicInteger(0)
        val driver = object : RecordingDriver {
            override val activeCount = 0
            override fun isRecording(sessionKey: String) = false
            override val canRecord = true
            override suspend fun record(streamer: Streamer) {
                starts.incrementAndGet()
                awaitCancellation()
            }
            override fun stop(sessionKey: String) = Unit
        }

        val engine = MonitorEngine(store, driver, { fakePlatform(liveState, PlatformId.DOUYIN) }, { testScheduler.currentTime })
        val job = launch { engine.run() }
        try {
            runCurrent()
            assertEquals(0, starts.get())
            assertEquals(MonitorPhase.SKIPPED, engine.status("s1").phase)

            store.clearSkippedLive("s1")
            engine.clearSkippedAndCheckNow("s1")
            advanceTimeBy(1_500L)
            runCurrent()

            assertEquals(1, starts.get())
            assertEquals(MonitorPhase.RECORDING, engine.status("s1").phase)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun `cancelling skip while short skipped session is still stopping does not enter BACKOFF`() = runTest {
        val store = MonitorStore(File(tempFolder.newFolder(), "skip_cancel_race.json"))
        store.updateConfig { it.copy(pollIntervalSeconds = 10) }
        val streamer = Streamer("s1", PlatformId.DOUYIN, "600", "600", liveMode = LiveTriggerMode.FULL_RECORD)
        store.upsert(streamer)

        val liveState = AtomicReference<LiveState>(LiveState.Living(liveSessionId = "live_600"))
        val starts = AtomicInteger(0)
        val allowStopFinish = CompletableDeferred<Unit>()
        val driver = object : RecordingDriver {
            @Volatile var recording = false
            override val activeCount: Int get() = if (recording) 1 else 0
            override fun isRecording(sessionKey: String): Boolean = recording
            override val canRecord: Boolean = true
            override suspend fun record(streamer: Streamer) {
                val n = starts.incrementAndGet()
                recording = true
                try {
                    if (n == 1) allowStopFinish.await() else awaitCancellation()
                } finally {
                    recording = false
                }
            }
            override fun stop(sessionKey: String) = Unit
        }

        val engine = MonitorEngine(store, driver, { fakePlatform(liveState, PlatformId.DOUYIN) }, { testScheduler.currentTime })
        val job = launch { engine.run() }
        try {
            runCurrent()
            assertEquals(1, starts.get())
            advanceTimeBy(2_000L)
            runCurrent()

            // 先跳过并触发停止（但驱动尚未收尾返回），紧接着用户点击取消跳过
            store.skipCurrentLive("s1", SkippedLiveSession(skippedAtMillis = testScheduler.currentTime, liveSessionId = "live_600"))
            engine.markSkipped("s1")
            store.clearSkippedLive("s1")
            engine.clearSkippedAndCheckNow("s1")
            // 此时旧会话才返回（耗时 < 20s）
            allowStopFinish.complete(Unit)
            advanceTimeBy(1_500L)
            runCurrent()

            assertTrue("绝不能进入退避状态，实际为 ${engine.status("s1").phase}", engine.status("s1").phase != MonitorPhase.BACKOFF)
            assertEquals(2, starts.get())
            assertEquals(MonitorPhase.RECORDING, engine.status("s1").phase)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun `backward wall-clock jump resets offline confirmation instead of wedging skip forever`() = runTest {
        val store = MonitorStore(File(tempFolder.newFolder(), "skip_clock_back.json"))
        store.updateConfig { it.copy(pollIntervalSeconds = 10) }
        val streamer = Streamer("s1", PlatformId.CHANNELS, "ch2", "ch2", liveMode = LiveTriggerMode.FULL_RECORD)
        store.upsert(streamer)
        store.skipCurrentLive("s1", SkippedLiveSession(skippedAtMillis = 500_000L, offlineSinceMillis = 600_000L))

        val nowRef = java.util.concurrent.atomic.AtomicLong(100_000L)
        val liveState = AtomicReference<LiveState>(LiveState.Offline)
        val driver = object : RecordingDriver {
            override val activeCount = 0
            override fun isRecording(sessionKey: String) = false
            override val canRecord = true
            override suspend fun record(streamer: Streamer) = awaitCancellation()
            override fun stop(sessionKey: String) = Unit
        }

        val engine = MonitorEngine(store, driver, { fakePlatform(liveState, PlatformId.CHANNELS) }, { nowRef.get() })
        val job = launch { engine.run() }
        try {
            runCurrent()
            assertEquals("时钟回拨后应重设 offlineSinceMillis", 100_000L, store.skippedSession("s1")?.offlineSinceMillis)
            assertTrue(store.isSkippedLive("s1"))

            nowRef.set(180_000L)
            engine.checkNow("s1")
            advanceTimeBy(1_500L)
            runCurrent()
            assertFalse("重设基准后再持续下播应正常解除跳过", store.isSkippedLive("s1"))
        } finally {
            job.cancel()
        }
    }
}
