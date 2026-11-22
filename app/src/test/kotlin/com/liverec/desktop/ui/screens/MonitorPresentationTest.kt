package com.liverec.desktop.ui.screens

import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.monitor.RoomStatus
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.ui.components.DesktopStatusTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitorPresentationTest {
    private fun streamer(id: String, platform: PlatformId = PlatformId.BILIBILI, name: String = "同名主播") =
        Streamer(id = id, platform = platform, roomInput = "12345", roomId = "12345", displayName = name)

    @Test
    fun `all monitor phases have a distinct status and active sessions override stale phases`() {
        val expected = mapOf(
            MonitorPhase.WAITING to MonitorUiStatus.Unknown,
            MonitorPhase.CHECKING to MonitorUiStatus.Checking,
            MonitorPhase.RECORDING to MonitorUiStatus.Recording,
            MonitorPhase.QUEUED to MonitorUiStatus.Queued,
            MonitorPhase.WATCH_ONLY to MonitorUiStatus.WatchOnly,
            MonitorPhase.BACKOFF to MonitorUiStatus.Backoff,
            MonitorPhase.DEAD to MonitorUiStatus.Dead,
        )
        assertEquals(expected.keys, MonitorPhase.entries.toSet())
        for ((phase, status) in expected) {
            val room = RoomStatus("a", phase)
            assertEquals(phase.name, status, monitorUiStatus(phase, false, room))
            assertEquals(phase.name, MonitorUiStatus.Recording, monitorUiStatus(phase, true, room))
        }
    }

    @Test
    fun `waiting is offline only for the exact confirmed note`() {
        for (note in listOf(null, "", "未开播 ", "可能未开播", "房间已结束", "请求失败")) {
            assertEquals(MonitorUiStatus.Unknown, monitorUiStatus(MonitorPhase.WAITING, false, RoomStatus("a", note = note)))
        }
        val offline = RoomStatus("a", note = "未开播")
        assertEquals(MonitorUiStatus.Offline, monitorUiStatus(MonitorPhase.WAITING, false, offline))
        assertEquals(MonitorUiStatus.Recording, monitorUiStatus(MonitorPhase.WAITING, true, offline))
    }

    @Test
    fun `diagnostics retain the error the note and rate limiting while showing severity`() {
        val room = RoomStatus("a", MonitorPhase.BACKOFF, lastError = "连接超时", note = "轮询退避", rateLimited = true)
        val badge = monitorStatusModel(MonitorUiStatus.Backoff, room)
        assertEquals("连接重试", badge.label)
        assertEquals(DesktopStatusTone.Warning, badge.tone)
        assertTrue(badge.detail.orEmpty().contains("连接超时"))
        assertTrue(badge.detail.orEmpty().contains("轮询退避"))
        assertTrue(badge.detail.orEmpty().contains("限流"))
        assertEquals(DesktopStatusTone.Critical, monitorStatusModel(MonitorUiStatus.Dead, room).tone)
        assertEquals("排队待录制", monitorStatusModel(MonitorUiStatus.Queued, room).label)
        assertEquals("仅监听", monitorStatusModel(MonitorUiStatus.WatchOnly, room).label)
    }

    @Test
    fun `engine phase alone presents preparation rather than active recording`() {
        val s = streamer("a")
        val statuses = mapOf(s.id to RoomStatus(s.id, MonitorPhase.RECORDING))
        val preparing = stableMonitorRows(listOf(s), statuses, emptySet()).single()
        assertEquals(MonitorUiStatus.Recording, preparing.uiStatus)
        assertFalse(preparing.activeRecording)
        assertEquals("准备录制", preparing.presentedStatus().label)

        val recording = stableMonitorRows(listOf(s), statuses, setOf(s.sessionKey)).single()
        assertTrue(recording.activeRecording)
        assertEquals("录制中", recording.presentedStatus().label)
    }

    @Test
    fun `same name and numeric room on different platforms preserve identity and current and legacy matches`() {
        val a = streamer("z")
        val b = streamer("a", PlatformId.DOUYIN)
        val c = streamer("m", PlatformId.HUYA)
        val streamers = listOf(a, b, c)
        val before = stableMonitorRows(streamers, emptyMap(), emptySet())
        val statuses = mapOf(a.id to RoomStatus(a.id, MonitorPhase.QUEUED), c.id to RoomStatus(c.id, MonitorPhase.DEAD))
        val after = stableMonitorRows(streamers, statuses, setOf(a.sessionKey, "DOUYIN:12345"))

        assertEquals(listOf("z", "a", "m"), before.map { it.streamer.id })
        assertEquals(listOf("z", "a", "m"), after.map { it.streamer.id })
        assertEquals(listOf(true, true, false), after.map { it.activeRecording })
        assertEquals(listOf(MonitorUiStatus.Recording, MonitorUiStatus.Recording, MonitorUiStatus.Dead), after.map { it.uiStatus })
        assertEquals(listOf("z", "a", "m"), filterMonitorRows(after, "12345", null, null).map { it.streamer.id })
    }

    @Test
    fun `directory search uses platform and room and intersects platform and status independently`() {
        val a = streamer("a")
        val b = streamer("b", PlatformId.DOUYIN)
        val c = streamer("c", PlatformId.HUYA)
        val streamers = listOf(a, b, c)
        val directory = mapOf(
            "bilibili:12345" to RoomDirectory.Entry("Moonwork", "阿蓝", fetchedAtMillis = 100L),
            "douyin:12345" to RoomDirectory.Entry("Sunwork", "阿橙", fetchedAtMillis = 100L),
            "huya:12345" to RoomDirectory.Entry("过期资料", null, fetchedAtMillis = -RoomDirectory.TTL_MILLIS),
        )
        val statuses = mapOf(
            a.id to RoomStatus(a.id, MonitorPhase.BACKOFF),
            b.id to RoomStatus(b.id, MonitorPhase.WATCH_ONLY),
        )
        val rows = stableMonitorRows(streamers, statuses, emptySet(), monitorDirectoryTextByStreamerId(streamers, directory, nowMillis = 100L))
        assertEquals(listOf("a"), filterMonitorRows(rows, "  MOONWORK ", PlatformId.BILIBILI, MonitorUiStatus.Backoff).map { it.streamer.id })
        assertEquals(listOf("b"), filterMonitorRows(rows, "阿橙", null, null).map { it.streamer.id })
        assertTrue(filterMonitorRows(rows, "阿橙", PlatformId.BILIBILI, null).isEmpty())
        assertTrue(filterMonitorRows(rows, "Moonwork", PlatformId.DOUYIN, MonitorUiStatus.Backoff).isEmpty())
        assertTrue(filterMonitorRows(rows, "Moonwork", PlatformId.BILIBILI, MonitorUiStatus.WatchOnly).isEmpty())
        assertTrue(filterMonitorRows(rows, "过期资料", null, null).isEmpty())
    }

    @Test
    fun `fifty suffix only names remain individually findable and preserve full display names`() {
        val prefix = "同一个超长主播前缀".repeat(6)
        val streamers = (50 downTo 1).map { n ->
            streamer("fixture-$n", name = "$prefix${n.toString().padStart(2, '0')}")
        }
        val rows = stableMonitorRows(streamers, emptyMap(), emptySet())
        assertEquals((50 downTo 1).map { "fixture-$it" }, rows.map { it.streamer.id })
        for (s in streamers) {
            val match = filterMonitorRows(rows, s.displayName, null, MonitorUiStatus.Unknown).single()
            assertEquals(s.id, match.streamer.id)
            assertEquals(s.displayName, match.streamer.displayName)
        }
    }
}
