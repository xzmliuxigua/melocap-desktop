package com.liverec.desktop.replay

import com.liverec.desktop.data.LiveTriggerMode
import com.liverec.desktop.data.LiveTriggerMode.FULL_RECORD
import com.liverec.desktop.data.LiveTriggerMode.INSTANT_REPLAY
import com.liverec.desktop.data.LiveTriggerMode.WATCH_ONLY
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.MonitorStore
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.MonitorEngine
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RecordingDriver
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.platform.LivePlatform
import com.liverec.desktop.platform.LiveState
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.QualityOption
import com.liverec.desktop.recorder.RecordingStorage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class MonitorEngineReplayTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun `live replay buffers without recording and stops on monitor exit`() = runTest {
        val replay = streamer("replay", INSTANT_REPLAY)
        withMonitor(replay) {
            assertEquals(MonitorPhase.REPLAY_BUFFERING, engine.status(replay.id).phase)
            assertEquals(listOf(replay.sessionKey), driver.replaysStarted)
            assertTrue(driver.recordingsStarted.isEmpty())

            monitorJob.cancelAndJoin()
            runCurrent()
            assertEquals(listOf(replay.sessionKey), driver.replaysStopped)
            assertTrue(driver.recordingsStopped.isEmpty())
            assertEquals(0, driver.activeReplayCount)
        }
    }

    @Test
    fun `recording and replay share slots before and after driver publication`() = runTest {
        val full = streamer("full", FULL_RECORD)
        val replay = streamer("replay", INSTANT_REPLAY)
        val queuedReplay = streamer("queued-replay", INSTANT_REPLAY)
        val queuedFull = streamer("queued-full", FULL_RECORD)
        withMonitor(full, replay, queuedReplay, queuedFull, limit = 2) {
            assertEquals(MonitorPhase.RECORDING, engine.status(full.id).phase)
            assertEquals(MonitorPhase.REPLAY_BUFFERING, engine.status(replay.id).phase)
            assertEquals(listOf(full.sessionKey), driver.recordingsStarted)
            assertEquals(listOf(replay.sessionKey), driver.replaysStarted)
            // 首轮轮询先占用派发额度，驱动实际启动后也不能漏计或双计。
            val queued = listOf(queuedReplay, queuedFull)
            repeat(2) { pass ->
                queued.forEach { streamer ->
                    val status = engine.status(streamer.id)
                    assertEquals(CLOCK_START + pass * 1_000L, status.lastCheckAtMillis)
                    assertEquals(MonitorPhase.QUEUED, status.phase)
                    assertEquals("已开播，但并发额度已满（2/2）", status.note)
                }
                if (pass == 0) {
                    queued.forEach { engine.checkNow(it.id) }
                    tick()
                }
            }
            assertEquals(1, driver.activeCount)
            assertEquals(1, driver.activeReplayCount)
        }
    }

    @Test
    fun `driver reported replay is skipped even when not dispatched by this monitor`() = runTest {
        val replay = streamer("external", INSTANT_REPLAY)
        val driver = FakeDriver()
        val existing = launch { driver.bufferReplay(replay) }
        runCurrent()
        try {
            withMonitor(replay, driver = driver) {
                assertEquals(0L, engine.status(replay.id).lastCheckAtMillis)
                assertEquals(listOf(replay.sessionKey), driver.replaysStarted)
            }
            assertTrue(driver.replaysStopped.isEmpty())
        } finally {
            existing.cancelAndJoin()
        }
    }

    @Test
    fun `disabling or removing a streamer stops its replay`() = runTest {
        val disabled = streamer("disabled", INSTANT_REPLAY)
        val removed = streamer("removed", INSTANT_REPLAY)
        withMonitor(disabled, removed) {
            assertEquals(2, driver.activeReplayCount)

            store.setEnabled(disabled.id, false)
            store.remove(removed.id)
            tick()

            assertEquals(setOf(disabled.sessionKey, removed.sessionKey), driver.replaysStopped.toSet())
            assertTrue(driver.recordingsStopped.isEmpty())
            assertEquals(0, driver.activeReplayCount)
            assertFalse(engine.statuses.value.containsKey(removed.id))
        }
    }

    @Test
    fun `switching replay to watch only stops buffering and only checks live status`() = runTest {
        val replay = streamer("switch-to-watch", INSTANT_REPLAY)
        withMonitor(replay) {
            store.setLiveMode(replay.id, WATCH_ONLY)
            tick(2_000L)

            assertEquals(listOf(replay.sessionKey), driver.replaysStopped)
            assertEquals(MonitorPhase.WATCH_ONLY, engine.status(replay.id).phase)
            assertEquals(listOf(replay.sessionKey), driver.replaysStarted)
            assertTrue(driver.recordingsStarted.isEmpty())
            assertTrue(driver.recordingsStopped.isEmpty())
        }
    }

    @Test
    fun `switching between replay and full recording stops the old session type`() = runTest {
        val room = streamer("switch-both-ways", INSTANT_REPLAY)
        withMonitor(room, limit = 1) {
            store.setLiveMode(room.id, FULL_RECORD)
            tick(2_000L)
            assertEquals(listOf(room.sessionKey), driver.replaysStopped)
            assertEquals(listOf(room.sessionKey), driver.recordingsStarted)
            assertEquals(MonitorPhase.RECORDING, engine.status(room.id).phase)

            store.setLiveMode(room.id, INSTANT_REPLAY)
            tick(2_000L)
            assertEquals(listOf(room.sessionKey), driver.recordingsStopped)
            assertEquals(listOf(room.sessionKey, room.sessionKey), driver.replaysStarted)
            assertEquals(MonitorPhase.REPLAY_BUFFERING, engine.status(room.id).phase)
        }
    }

    @Test
    fun `watch only never starts a session and replay queues when the driver is unavailable`() = runTest {
        val watch = streamer("watch", WATCH_ONLY)
        val legacy = Streamer("legacy", PlatformId.BILIBILI, "replay-test-legacy", "replay-test-legacy", autoRecord = false)
        val replay = streamer("unavailable", INSTANT_REPLAY)
        withMonitor(watch, legacy, replay, driver = FakeDriver(canRecord = false)) {
            assertEquals(MonitorPhase.WATCH_ONLY, engine.status(watch.id).phase)
            assertEquals(MonitorPhase.WATCH_ONLY, engine.status(legacy.id).phase)
            assertEquals(MonitorPhase.QUEUED, engine.status(replay.id).phase)
            assertTrue(driver.recordingsStarted.isEmpty())
            assertTrue(driver.replaysStarted.isEmpty())
        }
    }

    @Test
    fun `short replay backs off and long replay rechecks without marking a recording`() = runTest {
        val short = streamer("short", INSTANT_REPLAY).copy(lastRecordedAtMillis = 42L)
        val long = streamer("long", INSTANT_REPLAY).copy(lastRecordedAtMillis = 84L)
        withMonitor(short, long) {
            tick(5_000L)
            driver.finishReplay(short.sessionKey)
            runCurrent()
            val backoff = engine.status(short.id)
            assertEquals(MonitorPhase.BACKOFF, backoff.phase)
            assertEquals(1, backoff.consecutiveFailures)
            assertEquals(CLOCK_START + 5_000L + store.config.value.pollIntervalSeconds * 1000L, backoff.nextCheckAtMillis)

            tick(15_000L)
            driver.finishReplay(long.sessionKey)
            runCurrent()
            val recheck = engine.status(long.id)
            assertEquals(MonitorPhase.WAITING, recheck.phase)
            assertEquals(0, recheck.consecutiveFailures)
            assertEquals(CLOCK_START + 20_000L + 15_000L, recheck.nextCheckAtMillis)
            assertEquals(42L, store.find(short.id)!!.lastRecordedAtMillis)
            assertEquals(84L, store.find(long.id)!!.lastRecordedAtMillis)
        }
    }

    private fun streamer(id: String, mode: LiveTriggerMode): Streamer {
        val roomId = "replay-test-$id"
        return Streamer(id, PlatformId.BILIBILI, roomId, roomId).withLiveMode(mode)
    }

    private fun TestScope.tick(millis: Long = 1_000L) {
        advanceTimeBy(millis)
        runCurrent()
    }

    private suspend fun TestScope.withMonitor(
        vararg streamers: Streamer,
        limit: Int = MonitorConfig.DEFAULT_MAX_CONCURRENT_RECORDINGS,
        driver: FakeDriver = FakeDriver(),
        test: suspend Fixture.() -> Unit,
    ) {
        val previousRoot = RecordingStorage.root()
        val directory = temp.newFolder()
        val store = MonitorStore(File(directory, "monitor.json"))
        store.updateConfig { it.copy(maxConcurrentRecordings = limit, recordingRootPath = directory.absolutePath) }
        streamers.forEach { store.upsert(it) }
        val engine = MonitorEngine(store, driver, { livePlatform }, { CLOCK_START + testScheduler.currentTime })
        val monitorJob = launch { engine.run() }
        try {
            runCurrent()
            Fixture(store, engine, driver, monitorJob).test()
        } finally {
            try {
                monitorJob.cancelAndJoin()
                runCurrent()
                store.flush()
            } finally {
                streamers.forEach { RoomDirectory.forget(it.sessionKey) }
                RecordingStorage.setRootDirectory(previousRoot)
            }
        }
    }

    private data class Fixture(
        val store: MonitorStore,
        val engine: MonitorEngine,
        val driver: FakeDriver,
        val monitorJob: Job,
    )

    private val livePlatform = object : LivePlatform {
        override val id = PlatformId.BILIBILI
        override val qualityOptions = emptyList<QualityOption>()
        override suspend fun normalizeRoomId(input: String) = input
        override suspend fun checkLive(roomId: String) = LiveState.Living()
        override suspend fun resolveStream(roomId: String, quality: Int?) = error("调度单测不拉流")
    }

    private class FakeDriver(override val canRecord: Boolean = true) : RecordingDriver {
        val recordingsStarted = mutableListOf<String>()
        val replaysStarted = mutableListOf<String>()
        val recordingsStopped = mutableListOf<String>()
        val replaysStopped = mutableListOf<String>()
        private val recordings = mutableMapOf<String, CompletableDeferred<Unit>>()
        private val replays = mutableMapOf<String, CompletableDeferred<Unit>>()

        override val activeCount get() = recordings.size
        override val activeReplayCount get() = replays.size
        override fun isRecording(sessionKey: String) = sessionKey in recordings
        override fun isBuffering(sessionKey: String) = sessionKey in replays

        override suspend fun record(streamer: Streamer) {
            recordingsStarted += streamer.sessionKey
            hold(streamer.sessionKey, recordings)
        }

        override suspend fun bufferReplay(streamer: Streamer) {
            replaysStarted += streamer.sessionKey
            hold(streamer.sessionKey, replays)
        }

        override fun stop(sessionKey: String) {
            recordingsStopped += sessionKey
            recordings[sessionKey]?.complete(Unit)
        }

        override fun stopReplay(sessionKey: String) {
            replaysStopped += sessionKey
            replays[sessionKey]?.complete(Unit)
        }

        fun finishReplay(sessionKey: String) {
            replays.getValue(sessionKey).complete(Unit)
        }

        private suspend fun hold(sessionKey: String, sessions: MutableMap<String, CompletableDeferred<Unit>>) {
            val done = CompletableDeferred<Unit>()
            sessions[sessionKey] = done
            try {
                done.await()
            } finally {
                sessions.remove(sessionKey)
            }
        }
    }

    private companion object {
        const val CLOCK_START = 1_000_000L
    }
}
