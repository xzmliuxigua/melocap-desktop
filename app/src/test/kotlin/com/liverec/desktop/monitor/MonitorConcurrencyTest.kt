package com.liverec.desktop.monitor

import com.liverec.desktop.data.*
import com.liverec.desktop.platform.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class MonitorConcurrencyTest {
    @get:Rule val temp = TemporaryFolder()
    private val live = object : LivePlatform {
        override val id = PlatformId.BILIBILI
        override val qualityOptions = emptyList<QualityOption>()
        override suspend fun normalizeRoomId(input: String) = input
        override suspend fun checkLive(roomId: String) = LiveState.Living()
        override suspend fun resolveStream(roomId: String, quality: Int?) = error("No remote streams in scheduler test")
    }

    @Test fun `comparison shares the saved rooms and root without arming the scheduler until explicit resume`() = runTest {
        val file = File(temp.newFolder(), "monitor.json")
        val recordings = temp.newFolder().absolutePath
        val original = MonitorStore(file)
        original.updateConfig { it.copy(monitoringEnabled = true, recordingRootPath = recordings) }
        original.upsert(Streamer("room", PlatformId.BILIBILI, "321", "321", enabled = true))
        original.flush()
        val saved = file.readBytes()
        val shared = MonitorStore(file)
        val paused = MutableStateFlow(true)
        val states = mutableListOf<Boolean>()
        val demand = monitoringDemand(shared.config, shared.streamers, paused)
        val collector = launch { demand.toList(states) }
        try {
            runCurrent()
            assertEquals(listOf(false), states)
            assertEquals(original.streamers.value, shared.streamers.value)
            assertEquals(recordings, shared.config.value.recordingRootPath)
            assertTrue(shared.config.value.monitoringEnabled)
            shared.flush()
            assertArrayEquals(saved, file.readBytes())
            assertTrue(monitoringDemand(shared.config, shared.streamers, MutableStateFlow(false)).first())
            shared.updateConfig { it.copy(themeMode = "light") }
            shared.upsert(Streamer("other", PlatformId.BILIBILI, "123", "123", enabled = true))
            runCurrent()
            assertEquals(listOf(false), states)
            paused.value = false
            runCurrent()
            assertEquals(listOf(false, true), states)
            shared.updateConfig { it.copy(monitoringEnabled = false) }
            runCurrent()
            assertEquals(listOf(false, true, false), states)
        } finally {
            collector.cancelAndJoin()
            shared.flush()
        }
    }

    @Test fun `scheduler queues at finite limit and unlimited admits all twelve rooms`() = runTest {
        val store = MonitorStore(File(temp.newFolder(), "monitor.json"))
        store.updateConfig { it.copy(maxConcurrentRecordings = 2, recordingRootPath = temp.newFolder().absolutePath) }
        repeat(12) { store.upsert(Streamer("s$it", PlatformId.BILIBILI, "$it", "$it")) }
        val active = mutableSetOf<String>()
        val driver = object : RecordingDriver {
            override val activeCount get() = active.size
            override fun isRecording(sessionKey: String) = sessionKey in active
            override val canRecord = true
            override suspend fun record(streamer: Streamer) {
                active += streamer.sessionKey
                try { awaitCancellation() } finally { active -= streamer.sessionKey }
            }
            override fun stop(sessionKey: String) = Unit
        }
        val engine = MonitorEngine(store, driver, { live }, { testScheduler.currentTime })
        val job = launch { engine.run() }
        try {
            runCurrent()
            assertEquals(2, active.size)
            assertEquals(10, engine.statuses.value.values.count { it.phase == MonitorPhase.QUEUED })
            store.updateConfig { it.copy(maxConcurrentRecordings = 0) }
            repeat(12) { engine.checkNow("s$it") }
            advanceTimeBy(1000)
            runCurrent()
            assertEquals(12, active.size)
            assertTrue(engine.statuses.value.values.all { it.phase == MonitorPhase.RECORDING })
        } finally {
            job.cancelAndJoin()
            store.flush()
        }
        assertTrue(active.isEmpty())
    }
}
