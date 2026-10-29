package com.liverec.desktop.monitor

import com.liverec.desktop.data.Streamer
import com.liverec.desktop.platform.PlatformId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「只监控、不自动录」的房间开播时，通知该发谁、该撤谁。
 *
 * 这段判断跑在监控循环里，一旦出错全是**静默**的：不崩溃、不报错，只是烦人或者没用。
 * 函数的四路输入（只监控开关 / 相位 / 正在录的会话 / 上一帧通知过谁）里，
 * 后两路是外部传入的，最容易漏 —— 下面每条边界都钉了一个。
 */
class LiveAlertsTest {

    private fun streamer(id: String, autoRecord: Boolean = false) = Streamer(
        id = id,
        platform = PlatformId.BILIBILI,
        roomInput = "21452505",
        roomId = id,
        autoRecord = autoRecord,
    )

    private fun statuses(vararg pairs: Pair<String, MonitorPhase>) =
        pairs.associate { (id, phase) -> id to RoomStatus(streamerId = id, phase = phase) }

    /** 把「上一帧的结果」喂给下一帧，模拟监控循环。 */
    private fun next(
        previous: LiveAlerts,
        streamers: List<Streamer>,
        statuses: Map<String, RoomStatus>,
        recording: Set<String> = emptySet(),
    ) = liveAlerts(previous.notified, streamers, statuses, recording)

    // ──────────────────────── 第一次开播 ────────────────────────

    @Test
    fun `只监控的房间开播时发一次通知`() {
        val a = streamer("a")
        val result = liveAlerts(emptySet(), listOf(a), statuses("a" to MonitorPhase.WATCH_ONLY), emptySet())

        assertEquals(listOf("a"), result.fresh.map { it.id })
        assertEquals(setOf("a"), result.notified)
        assertTrue(result.settled.isEmpty())
    }

    @Test
    fun `同一个开播状态不会重复通知`() {
        // 状态流在整场直播里会推很多帧。少了「已经通知过」这道闸，
        // 用户会在一场直播里收到几十条一模一样的通知
        val a = streamer("a")
        val st = statuses("a" to MonitorPhase.WATCH_ONLY)
        val first = next(LiveAlerts.NONE, listOf(a), st)
        val second = next(first, listOf(a), st)
        val third = next(second, listOf(a), st)

        assertEquals(listOf("a"), first.fresh.map { it.id })
        assertTrue("第二帧又通知了一次", second.fresh.isEmpty())
        assertTrue("第三帧又通知了一次", third.fresh.isEmpty())
        assertEquals(setOf("a"), third.notified)
    }

    @Test
    fun `轮询期间的检测中过渡帧不算下播 不会重复通知`() {
        // 引擎每轮 checkOne 都先把相位写成 CHECKING、查完再写回 WATCH_ONLY，
        // 这两帧都会推给 liveAlerts。若把 CHECKING 当成「下播」，
        // 同一场直播每个轮询周期（默认 30 秒）都会重新通知一次
        val a = streamer("a")
        val live = statuses("a" to MonitorPhase.WATCH_ONLY)
        val checking = statuses("a" to MonitorPhase.CHECKING)

        var state = next(LiveAlerts.NONE, listOf(a), live)
        assertEquals(listOf("a"), state.fresh.map { it.id })

        repeat(3) {
            state = next(state, listOf(a), checking)
            assertTrue("检测中的过渡帧被当成了下播，通知被撤掉", state.settled.isEmpty())
            assertEquals("检测中的过渡帧把已通知记账清了", setOf("a"), state.notified)

            state = next(state, listOf(a), live)
            assertTrue("每轮轮询又通知了一次", state.fresh.isEmpty())
            assertEquals(setOf("a"), state.notified)
        }
    }

    @Test
    fun `检测中查出来真的下播了 下一帧仍然撤通知`() {
        // 过渡帧只是「还不知道」，一旦拿到下播结论就该照常撤掉，
        // 不能因为放过 CHECKING 就把真正的下播也吞了
        val a = streamer("a")
        val live = statuses("a" to MonitorPhase.WATCH_ONLY)
        val checking = statuses("a" to MonitorPhase.CHECKING)
        val offline = statuses("a" to MonitorPhase.WAITING)

        var state = next(LiveAlerts.NONE, listOf(a), live)
        state = next(state, listOf(a), checking)
        state = next(state, listOf(a), offline)

        assertEquals(listOf("a"), state.settled)
        assertTrue(state.notified.isEmpty())
    }

    @Test
    fun `自动录的房间不走这条通知`() {
        // 它自己就录上了，再弹一条「要不要录制」是多余的
        val a = streamer("a", autoRecord = true)
        val result = liveAlerts(
            emptySet(), listOf(a),
            // 相位给 WATCH_ONLY 是刻意的脏输入
            statuses("a" to MonitorPhase.WATCH_ONLY), emptySet(),
        )
        assertTrue(result.fresh.isEmpty())
        assertTrue(result.notified.isEmpty())
    }

    @Test
    fun `没开播就不通知`() {
        val a = streamer("a")
        listOf(
            MonitorPhase.WAITING,
            MonitorPhase.CHECKING,
            MonitorPhase.BACKOFF,
            MonitorPhase.DEAD,
            MonitorPhase.QUEUED,
            MonitorPhase.RECORDING,
        ).forEach { phase ->
            val result = liveAlerts(emptySet(), listOf(a), statuses("a" to phase), emptySet())
            assertTrue("相位 $phase 不该发开播通知", result.fresh.isEmpty())
        }
    }

    // ──────────────────────── 点「立即录制」之后 ────────────────────────

    @Test
    fun `开录之后通知要撤掉`() {
        // 用户点了通知上的「立即录制」。关键事实：房间的相位仍然是 WATCH_ONLY
        // —— 引擎在录制期间根本不轮询这个房间。所以只靠相位判断的话，
        // 「开播了，去录制」会一直挂在用户正在录的那个房间上面
        val a = streamer("a")
        val alerted = next(LiveAlerts.NONE, listOf(a), statuses("a" to MonitorPhase.WATCH_ONLY))

        val recording = next(
            alerted, listOf(a),
            statuses("a" to MonitorPhase.WATCH_ONLY),
            recording = setOf(a.sessionKey),
        )

        assertEquals(listOf("a"), recording.settled)
        assertTrue("撤掉通知之后不该马上又发一条", recording.fresh.isEmpty())
    }

    @Test
    fun `录完之后不会立刻又弹一次`() {
        // 用户刚按下停止，房间还在播。这时再问一次「要不要录制」是纯粹的骚扰
        val a = streamer("a")
        val st = statuses("a" to MonitorPhase.WATCH_ONLY)
        var state = next(LiveAlerts.NONE, listOf(a), st)
        state = next(state, listOf(a), st, recording = setOf(a.sessionKey))
        state = next(state, listOf(a), st) // 录制结束

        assertTrue("录制结束后又弹了一次开播通知", state.fresh.isEmpty())
    }

    // ──────────────────────── 下播、再开播 ────────────────────────

    @Test
    fun `下播时撤掉通知 再开播时重新通知`() {
        val a = streamer("a")
        val live = statuses("a" to MonitorPhase.WATCH_ONLY)
        val offline = statuses("a" to MonitorPhase.WAITING)

        val alerted = next(LiveAlerts.NONE, listOf(a), live)
        val down = next(alerted, listOf(a), offline)
        assertEquals(listOf("a"), down.settled)
        assertTrue("下播后还留在已通知集合里，下次开播就不会通知了", down.notified.isEmpty())

        // 又开播了 —— 这才是这条通知存在的意义，必须再响一次
        val again = next(down, listOf(a), live)
        assertEquals(listOf("a"), again.fresh.map { it.id })
    }

    @Test
    fun `监控整个停掉时 全部通知都撤掉`() {
        // MonitorHost.stop() 会把 statuses 清成空 map
        val a = streamer("a")
        val b = streamer("b")
        val both = statuses("a" to MonitorPhase.WATCH_ONLY, "b" to MonitorPhase.WATCH_ONLY)
        val alerted = next(LiveAlerts.NONE, listOf(a, b), both)

        val stopped = next(alerted, listOf(a, b), emptyMap())

        assertEquals(setOf("a", "b"), stopped.settled.toSet())
        assertTrue(stopped.notified.isEmpty())
    }

    // ──────────────────────── 当场改设置 ────────────────────────

    @Test
    fun `用户把只监控关掉时 通知要立刻撤`() {
        // **不能等下一次轮询。** 相位是引擎上一次查询写下的，关掉开关之后它还是
        // WATCH_ONLY，直到下一轮（可能 5 分钟后）才变
        val a = streamer("a")
        val live = statuses("a" to MonitorPhase.WATCH_ONLY)
        val alerted = next(LiveAlerts.NONE, listOf(a), live)

        val turnedOff = next(alerted, listOf(streamer("a", autoRecord = true)), live)

        assertEquals(listOf("a"), turnedOff.settled)
        assertTrue(turnedOff.notified.isEmpty())
    }

    @Test
    fun `房间被删掉时 通知也要撤`() {
        val a = streamer("a")
        val live = statuses("a" to MonitorPhase.WATCH_ONLY)
        val alerted = next(LiveAlerts.NONE, listOf(a), live)

        // 删掉之后 MonitorHost.streamers 里就没有它了，但 statuses 里可能还有残留
        val removed = next(alerted, emptyList(), live)

        assertEquals(listOf("a"), removed.settled)
    }

    // ──────────────────────── 多个房间 ────────────────────────

    @Test
    fun `同时三个房间开播 三条通知互不影响`() {
        val list = listOf(streamer("a"), streamer("b"), streamer("c"))
        val st = statuses(
            "a" to MonitorPhase.WATCH_ONLY,
            "b" to MonitorPhase.WATCH_ONLY,
            "c" to MonitorPhase.WATCH_ONLY,
        )
        val alerted = next(LiveAlerts.NONE, list, st)
        assertEquals(setOf("a", "b", "c"), alerted.fresh.map { it.id }.toSet())

        // b 开录了：只撤 b 那一条
        val partial = next(alerted, list, st, recording = setOf("bilibili:b"))
        assertEquals(listOf("b"), partial.settled)
        assertTrue(partial.fresh.isEmpty())
        assertEquals(setOf("a", "b", "c"), partial.notified)
    }

    @Test
    fun `settled 里不会出现从没通知过的东西`() {
        // 撤销是幂等的，但「从没发过却在撤」说明状态记账错了
        val a = streamer("a")
        val result = liveAlerts(
            emptySet(), listOf(a),
            statuses("a" to MonitorPhase.RECORDING), emptySet(),
        )
        assertTrue(result.settled.isEmpty())
        assertTrue(result.notified.isEmpty())
    }
}
