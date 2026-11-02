package com.liverec.desktop.recorder

import com.liverec.desktop.data.CleanupCandidate
import com.liverec.desktop.data.CleanupPlanner
import com.liverec.desktop.data.CleanupPolicy
import com.liverec.desktop.data.ConfigCodec
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.platform.PlatformId
import org.junit.Assert.*
import org.junit.Test

class CleanupPlannerTest {

    private val oneDay = 24L * 3600 * 1000
    private val now = 100L * oneDay

    @Test
    fun `keepForever candidate is protected from age cutoff deletion`() {
        val policy = CleanupPolicy(enabled = true, maxAgeDays = 7, maxTotalBytes = 0L)
        val oldNormal = CleanupCandidate(
            path = "/rec/old_normal",
            startedAtMillis = now - 10 * oneDay,
            sizeBytes = 1000L,
            active = false,
            keepForever = false,
        )
        val oldProtected = CleanupCandidate(
            path = "/rec/old_protected",
            startedAtMillis = now - 15 * oneDay,
            sizeBytes = 2000L,
            active = false,
            keepForever = true,
        )

        val plan = CleanupPlanner.plan(listOf(oldNormal, oldProtected), policy, now)
        assertEquals(1, plan.doomed.size)
        assertEquals("/rec/old_normal", plan.doomed.first().path)
        assertTrue(plan.protectedBytes >= 2000L)
    }

    @Test
    fun `keepForever candidate is protected from quota capacity deletion`() {
        val policy = CleanupPolicy(enabled = true, maxAgeDays = 0, maxTotalBytes = 2000L)
        val oldProtected = CleanupCandidate(
            path = "/rec/first_protected",
            startedAtMillis = 1000L,
            sizeBytes = 1500L,
            active = false,
            keepForever = true,
        )
        val oldNormal = CleanupCandidate(
            path = "/rec/second_normal",
            startedAtMillis = 2000L,
            sizeBytes = 1200L,
            active = false,
            keepForever = false,
        )

        // Total = 2700L, exceeds 2000L by 700L.
        // oldest is oldProtected, but keepForever means it cannot be deleted.
        // oldNormal should be doomed instead.
        val plan = CleanupPlanner.plan(listOf(oldProtected, oldNormal), policy, now)
        assertEquals(1, plan.doomed.size)
        assertEquals("/rec/second_normal", plan.doomed.first().path)
    }

    @Test
    fun `Streamer keepForever roundtrips through ConfigCodec`() {
        val streamer = Streamer(
            id = "bilibili:12345",
            platform = PlatformId.BILIBILI,
            roomInput = "12345",
            roomId = "12345",
            displayName = "重要主播",
            keepForever = true,
        )

        val json = ConfigCodec.encodeStreamer(streamer)
        assertTrue(json.getBoolean("keepForever"))

        val decoded = ConfigCodec.decodeStreamer(json)
        assertNotNull(decoded)
        assertTrue(decoded!!.keepForever)

        val normalStreamer = streamer.copy(keepForever = false)
        val normalJson = ConfigCodec.encodeStreamer(normalStreamer)
        assertFalse(normalJson.getBoolean("keepForever"))
        assertFalse(ConfigCodec.decodeStreamer(normalJson)!!.keepForever)
    }
}
