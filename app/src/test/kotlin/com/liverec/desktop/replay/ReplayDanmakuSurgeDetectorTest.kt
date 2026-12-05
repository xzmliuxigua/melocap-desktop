package com.liverec.desktop.replay

import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.GiftMeta
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.ReplaySurgeSensitivity
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.replay.ReplayDanmakuSurgeDetector.Decision
import com.liverec.desktop.replay.ReplayDanmakuSurgeDetector.IgnoreReason
import com.liverec.desktop.ui.formatReplaySavedToastMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ReplayDanmakuSurgeDetectorTest {

    private fun chat(atMillis: Long, text: String = "666", uid: Long = 1L) = DanmakuItem(
        atMillis = atMillis,
        text = text,
        user = "user-$uid",
        uid = uid,
        kind = DanmakuKind.CHAT,
    )

    private fun superChat(atMillis: Long, text: String = "SC 来了", price: Int = 30) = DanmakuItem(
        atMillis = atMillis,
        text = text,
        user = "sc-user",
        uid = 99L,
        kind = DanmakuKind.SUPER_CHAT,
        price = price,
        holdMillis = 30_000L,
    )

    private fun gift(atMillis: Long, price: Int = 10, withBiliMeta: Boolean = true) = DanmakuItem(
        atMillis = atMillis,
        text = "小花 ×5",
        user = "gift-user",
        uid = 88L,
        kind = DanmakuKind.GIFT,
        price = price,
        gift = if (withBiliMeta) {
            GiftMeta(
                sourcePlatform = "bilibili",
                giftId = 1,
                giftName = "小花",
                count = 5,
                coinType = "gold",
                totalCoin = price * 1_000,
            )
        } else null,
    )

    private fun detector(
        platform: PlatformId? = PlatformId.BILIBILI,
        enabled: Boolean = true,
        sensitivity: ReplaySurgeSensitivity = ReplaySurgeSensitivity.BALANCED,
        cooldownSeconds: Int = 60,
        warmupMillis: Long = 20_000L,
        minBufferedMillis: Long = 15_000L,
    ) = ReplayDanmakuSurgeDetector(
        sessionPlatform = platform,
        enabled = enabled,
        sensitivity = sensitivity,
        cooldownSeconds = cooldownSeconds,
        warmupMillis = warmupMillis,
        minBufferedMillis = minBufferedMillis,
    )

    private fun feedWindow(
        detector: ReplayDanmakuSurgeDetector,
        startMillis: Long,
        count: Int,
        stepMillis: Long = 200L,
        bufferedMillis: Long = 60_000L,
        savingCount: Int = 0,
        targetWindowMillis: Long = 300_000L,
    ): List<Decision> = (0 until count).map { i ->
        detector.onDanmaku(
            item = chat(startMillis + i * stepMillis, uid = (i + 1).toLong()),
            bufferedMillis = bufferedMillis,
            isBuffering = true,
            savingCount = savingCount,
            targetWindowMillis = targetWindowMillis,
        )
    }

    @Test
    fun `warmup protection blocks bursts during initial buffering and late collector startup`() {
        val d = detector(warmupMillis = 20_000L)
        val warmupDecisions = feedWindow(d, startMillis = 5_000L, count = 20, stepMillis = 100L, bufferedMillis = 19_000L)
        assertTrue(warmupDecisions.all { it is Decision.Ignored && it.reason == IgnoreReason.WARMUP })

        val late = detector(warmupMillis = 20_000L)
        late.markCollectorStarted(mediaMillis = 25_000L)
        val lateDecisions = feedWindow(late, startMillis = 26_000L, count = 15, stepMillis = 100L, bufferedMillis = 30_000L)
        assertTrue(lateDecisions.all { it is Decision.Ignored && it.reason == IgnoreReason.WARMUP })

        val afterLateWarmup = feedWindow(late, startMillis = 42_000L, count = 10, stepMillis = 200L, bufferedMillis = 45_000L)
        assertTrue(afterLateWarmup.any { it is Decision.Triggered })
    }

    @Test
    fun `stream activity requires running recorder and a positive recent tag timestamp`() {
        assertFalse(isReplayStreamActive(running = true, lastTagAtMillis = 0L, nowMillis = 10_000L))
        assertFalse(isReplayStreamActive(running = true, lastTagAtMillis = -1L, nowMillis = 10_000L))
        assertFalse(isReplayStreamActive(running = false, lastTagAtMillis = 10_000L, nowMillis = 10_000L))
        assertFalse(isReplayStreamActive(running = true, lastTagAtMillis = 10_001L, nowMillis = 10_000L))
        assertTrue(isReplayStreamActive(running = true, lastTagAtMillis = 10_000L, nowMillis = 10_000L))
    }

    @Test
    fun `stream activity expires only after four seconds without a tag`() {
        assertTrue(isReplayStreamActive(running = true, lastTagAtMillis = 10_000L, nowMillis = 13_999L))
        assertTrue(isReplayStreamActive(running = true, lastTagAtMillis = 10_000L, nowMillis = 14_000L))
        assertFalse(isReplayStreamActive(running = true, lastTagAtMillis = 10_000L, nowMillis = 14_001L))
        // 媒体时间不再前进时，即使录制器仍在重连运行，也不能把后续弹幕当作新画面的激增。
        assertFalse(isReplayStreamActive(running = true, lastTagAtMillis = 10_000L, nowMillis = 70_000L))
        assertTrue(isReplayStreamActive(running = true, lastTagAtMillis = 70_000L, nowMillis = 70_001L))
    }

    @Test
    fun `collector restart after stream recovery enforces a fresh media time warmup`() {
        val d = detector(warmupMillis = 0L)
        val stallTracker = ReplayStreamStallTracker()
        d.markCollectorStarted(0L)
        assertTrue(stallTracker.observe(streamIsActive = true))
        // 断流前短窗已接近门槛，恢复时的弹幕不能借用旧累计立即触发。
        val beforeStall = feedWindow(d, startMillis = 30_000L, count = 7, stepMillis = 0L)
        assertTrue(beforeStall.all { it is Decision.Ignored && it.reason == IgnoreReason.BELOW_ABSOLUTE_THRESHOLD })

        assertFalse(stallTracker.observe(streamIsActive = false))
        var recoveryResets = 0
        assertTrue(stallTracker.observe(streamIsActive = true) {
            recoveryResets++
            d.markCollectorStarted(31_000L)
        })
        assertTrue("持续活跃仍应保持活跃", stallTracker.observe(streamIsActive = true) { recoveryResets++ })
        assertEquals("一次停滞恢复只重设一次预热起点", 1, recoveryResets)
        val onRecovery = feedWindow(d, startMillis = 31_000L, count = 20, stepMillis = 0L)
        assertTrue(onRecovery.all { it is Decision.Ignored && it.reason == IgnoreReason.WARMUP })
        val justBeforeReady = d.onDanmaku(chat(45_999L), bufferedMillis = 60_000L)
        assertEquals(IgnoreReason.WARMUP, (justBeforeReady as Decision.Ignored).reason)

        // 预热按媒体时间走满 15 秒才结束；恢复瞬间的同时间戳弹幕已经退出短窗。
        val ready = d.onDanmaku(chat(46_000L), bufferedMillis = 60_000L)
        assertEquals(IgnoreReason.BELOW_ABSOLUTE_THRESHOLD, (ready as Decision.Ignored).reason)
        assertEquals(2, ready.burstCount)
        val realSurge = feedWindow(d, startMillis = 60_000L, count = 8, stepMillis = 100L)
        assertEquals(1, realSurge.count { it is Decision.Triggered })
    }

    @Test
    fun `collector restart preserves cooldown from an earlier save`() {
        val d = detector(cooldownSeconds = 60, warmupMillis = 0L)
        d.markSaved(30_000L)
        d.markCollectorStarted(31_000L)

        val afterWarmup = feedWindow(d, startMillis = 46_000L, count = 20, stepMillis = 0L)
        assertTrue(afterWarmup.all { it is Decision.Ignored && it.reason == IgnoreReason.COOLDOWN })
        val afterCooldown = feedWindow(d, startMillis = 90_000L, count = 8, stepMillis = 100L)
        assertEquals(1, afterCooldown.count { it is Decision.Triggered })
    }

    @Test
    fun `insufficient buffer duration or non-buffering state prevents saving`() {
        val d = detector(warmupMillis = 20_000L, minBufferedMillis = 15_000L)
        val notBuffering = d.onDanmaku(chat(25_000L), bufferedMillis = 20_000L, isBuffering = false)
        assertEquals(IgnoreReason.BUFFER_NOT_READY, (notBuffering as Decision.Ignored).reason)

        val tooShort = feedWindow(d, startMillis = 25_000L, count = 12, stepMillis = 100L, bufferedMillis = 10_000L)
        assertTrue(tooShort.all { it is Decision.Ignored && it.reason == IgnoreReason.INSUFFICIENT_BUFFER })

        val enoughBuffer = detector(warmupMillis = 20_000L, minBufferedMillis = 15_000L)
        val ready = feedWindow(enoughBuffer, startMillis = 25_000L, count = 12, stepMillis = 100L, bufferedMillis = 15_000L)
        assertTrue(ready.any { it is Decision.Triggered })
    }

    @Test
    fun `quiet room ignores stray chats below absolute threshold but triggers on real burst`() {
        val d = detector(sensitivity = ReplaySurgeSensitivity.BALANCED)
        // 预热之后有少量零星弹幕（5 条 < 8 条），不得误触。
        val stray = feedWindow(d, startMillis = 25_000L, count = 5, stepMillis = 500L, bufferedMillis = 30_000L)
        assertTrue(stray.all { it is Decision.Ignored && it.reason == IgnoreReason.BELOW_ABSOLUTE_THRESHOLD })

        // 冷却期外再来一次 10 条短窗突发（基线仍极低），应立刻触发。
        val burst = feedWindow(d, startMillis = 40_000L, count = 10, stepMillis = 300L, bufferedMillis = 45_000L)
        val triggered = burst.filterIsInstance<Decision.Triggered>().single()
        assertEquals(8, triggered.minRequiredBurstCount)
        assertTrue(triggered.burstCount >= 8)
        assertTrue(triggered.ratio >= 2.5)
        assertTrue(triggered.summary.contains("秒内"))
    }

    @Test
    fun `busy room ignores normal high chat traffic and only triggers on relative surge`() {
        val d = detector(sensitivity = ReplaySurgeSensitivity.BALANCED)
        // 持续 60 秒 5 条/秒（每 5 秒 25 条）的稳定热闹直播间，前 20 秒也在预热保护内。
        for (sec in 0 until 65) {
            val decisions = feedWindow(
                detector = d,
                startMillis = sec * 1_000L,
                count = 5,
                stepMillis = 150L,
                bufferedMillis = (sec + 1) * 1_000L,
            )
            if (sec >= 20) {
                // 稳态 5 条/秒期间，基线稳定在 ~5/s，65 秒前都不得因为“绝对数量大”而误触。
                assertFalse("稳态热闹房间第 ${sec}s 不应误触发：$decisions", decisions.any { it is Decision.Triggered })
            }
        }

        // 在 5 条/秒基础上略微波动（7 条/秒 = 35 条/5s，仅 1.4 倍基线），仍不应触发。
        val mildWave = feedWindow(d, startMillis = 66_000L, count = 10, stepMillis = 100L, bufferedMillis = 68_000L)
        assertFalse(mildWave.any { it is Decision.Triggered })

        // 真正的高能爆屏（短窗 5 秒内 60+ 条，超过 2.5 倍基线 12.5 条/秒）：必须触发。
        val realSurge = feedWindow(d, startMillis = 75_000L, count = 65, stepMillis = 60L, bufferedMillis = 80_000L)
        val triggered = realSurge.filterIsInstance<Decision.Triggered>().single()
        assertTrue("高热房间倍率应至少达到 2.5 倍，实际 ${triggered.ratio}", triggered.ratio >= 2.5)
    }

    @Test
    fun `synthetic gift banners and member notices never trigger surge while chat and super chat do`() {
        val d = detector(platform = PlatformId.BILIBILI, sensitivity = ReplaySurgeSensitivity.HIGH)
        // 短时间内连续 40 条礼物横幅 + 10 条大航海 + 10 条系统杂项，绝不能触发自动回放。
        repeat(40) { i ->
            val res = d.onDanmaku(gift(25_000L + i * 50L), bufferedMillis = 30_000L)
            assertEquals(IgnoreReason.NON_SURGE_KIND, (res as Decision.Ignored).reason)
        }
        repeat(10) { i ->
            val res = d.onDanmaku(
                DanmakuItem(27_000L + i * 50L, "开通舰长", "vip", 1L, DanmakuKind.MEMBER),
                bufferedMillis = 30_000L,
            )
            assertEquals(IgnoreReason.NON_SURGE_KIND, (res as Decision.Ignored).reason)
        }
        repeat(10) { i ->
            val res = d.onDanmaku(
                DanmakuItem(28_000L + i * 50L, "系统通知", "sys", 0L, DanmakuKind.OTHER),
                bufferedMillis = 30_000L,
            )
            assertEquals(IgnoreReason.NON_SURGE_KIND, (res as Decision.Ignored).reason)
        }

        // 再发真实 CHAT + SUPER_CHAT 组合达标即触发。
        val chatPart = (0 until 4).map { i ->
            d.onDanmaku(chat(35_000L + i * 300L), bufferedMillis = 40_000L)
        }
        assertFalse(chatPart.any { it is Decision.Triggered })
        val sc1 = d.onDanmaku(superChat(36_500L), bufferedMillis = 40_000L)
        assertTrue(sc1 is Decision.Ignored)
        val sc2 = d.onDanmaku(superChat(37_000L), bufferedMillis = 40_000L)
        assertTrue(sc2 is Decision.Triggered)
    }

    @Test
    fun `cooldown savingCount and manual save guard prevent duplicate saves`() {
        val d = detector(cooldownSeconds = 60)
        // 首次在 30s 触发。
        val first = feedWindow(d, startMillis = 30_000L, count = 10, stepMillis = 200L, bufferedMillis = 35_000L)
        assertEquals(1, first.count { it is Decision.Triggered })

        // 冷却期内（+20s = 50s）再次爆屏，应被 COOLDOWN 拦截。
        val duringCooldown = feedWindow(d, startMillis = 50_000L, count = 15, stepMillis = 150L, bufferedMillis = 55_000L)
        assertTrue(duringCooldown.all { it is Decision.Ignored && it.reason == IgnoreReason.COOLDOWN })

        // 冷却已过（+65s = 95s），但仍有导出在进行（savingCount = 1），应被 SAVE_IN_PROGRESS 拦截。
        val whileSaving = feedWindow(
            d,
            startMillis = 95_000L,
            count = 15,
            stepMillis = 100L,
            bufferedMillis = 98_000L,
            savingCount = 1,
        )
        assertTrue(whileSaving.all { it is Decision.Ignored && it.reason == IgnoreReason.SAVE_IN_PROGRESS })

        // 导出结束（savingCount = 0），且超过冷却期与旧突发已淡出短窗，新突发（105s）可再次触发。
        val second = feedWindow(d, startMillis = 105_000L, count = 15, stepMillis = 150L, bufferedMillis = 110_000L)
        assertEquals(1, second.count { it is Decision.Triggered })

        // 手动保存刷新冷却点后，紧随其后的迟到弹幕不得立即再次自动触发。
        d.markSaved(170_000L)
        val rightAfterManual = feedWindow(d, startMillis = 172_000L, count = 15, stepMillis = 100L, bufferedMillis = 175_000L)
        assertTrue(rightAfterManual.all { it is Decision.Ignored && it.reason == IgnoreReason.COOLDOWN })
    }

    @Test
    fun `past outlier spike does not permanently blind quiet room after cooldown`() {
        val d = detector(cooldownSeconds = 30, sensitivity = ReplaySurgeSensitivity.BALANCED)
        // 30s 时冷清房间来了一次超大刷屏（50 条弹幕），触发第一次保存。
        val hugeSpike = feedWindow(d, startMillis = 30_000L, count = 50, stepMillis = 60L, bufferedMillis = 35_000L)
        assertEquals(1, hugeSpike.count { it is Decision.Triggered })

        // 35s..70s 恢复冷清（每 5s 仅 1 条）。
        for (t in 38_000L..68_000L step 5_000L) {
            d.onDanmaku(chat(t), bufferedMillis = t)
        }

        // 75s 时再来一次正常规模激增（10 条），由于裁剪均值排除了旧的单一峰值桶，仍能正常触发。
        val nextSurge = feedWindow(d, startMillis = 75_000L, count = 10, stepMillis = 200L, bufferedMillis = 80_000L)
        assertEquals(1, nextSurge.count { it is Decision.Triggered })
    }

    @Test
    fun `sensitivity presets and toggle updates take effect dynamically`() {
        val high = detector(sensitivity = ReplaySurgeSensitivity.HIGH)
        val balanced = detector(sensitivity = ReplaySurgeSensitivity.BALANCED)
        val low = detector(sensitivity = ReplaySurgeSensitivity.LOW)

        // 6 条短窗仅触发 HIGH
        assertTrue(feedWindow(high, 30_000L, 6, 300L, 35_000L).any { it is Decision.Triggered })
        assertFalse(feedWindow(balanced, 30_000L, 6, 300L, 35_000L).any { it is Decision.Triggered })
        assertFalse(feedWindow(low, 30_000L, 6, 300L, 35_000L).any { it is Decision.Triggered })

        // 再切到关闭，即便大爆发也不触发；重新开启后立即恢复。
        high.updateConfig(enabled = false, sensitivity = ReplaySurgeSensitivity.HIGH, cooldownSeconds = 30)
        val disabled = feedWindow(high, 70_000L, 15, 100L, 75_000L)
        assertTrue(disabled.all { it is Decision.Ignored && it.reason == IgnoreReason.DISABLED })

        high.updateConfig(enabled = true, sensitivity = ReplaySurgeSensitivity.LOW, cooldownSeconds = 30)
        // 8 条不够 LOW（14 条）
        assertFalse(feedWindow(high, 85_000L, 8, 200L, 90_000L).any { it is Decision.Triggered })
        // 补齐到 14 条以上即触发
        assertTrue(feedWindow(high, 92_000L, 14, 150L, 95_000L).any { it is Decision.Triggered })
    }

    @Test
    fun `applyConfigUpdate stores disabled auto-save policy for sessions created afterward`() {
        ReplayController.configure(
            replayDurationSeconds = { 111 },
            replayMaxBufferBytes = { 111L },
            replayAutoSaveOnDanmakuSurge = { true },
            replaySurgeSensitivity = { ReplaySurgeSensitivity.HIGH },
            replaySurgeCooldownSeconds = { 11 },
        )

        try {
            ReplayController.applyConfigUpdate(
                globalDurationSeconds = 222,
                maxBufferBytes = 22_222L,
                autoSaveOnDanmakuSurge = false,
                surgeSensitivity = ReplaySurgeSensitivity.LOW,
                surgeCooldownSeconds = 42,
            )

            assertEquals(222, replayControllerProvider<Int>("replayDurationSecondsProvider")())
            assertEquals(22_222L, replayControllerProvider<Long>("replayMaxBufferBytesProvider")())
            assertFalse(replayControllerProvider<Boolean>("replayAutoSaveOnDanmakuSurgeProvider")())
            assertEquals(
                ReplaySurgeSensitivity.LOW,
                replayControllerProvider<ReplaySurgeSensitivity>("replaySurgeSensitivityProvider")(),
            )
            assertEquals(42, replayControllerProvider<Int>("replaySurgeCooldownSecondsProvider")())
        } finally {
            ReplayController.configure()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> replayControllerProvider(name: String): () -> T =
        ReplayController.javaClass.getDeclaredField(name).apply { isAccessible = true }
            .get(ReplayController) as () -> T

    @Test
    fun `ReplayController config hooks and ReplaySaveEvent toast distinguish auto surge saves`() {
        ReplayController.configure(
            replayAutoSaveOnDanmakuSurge = { false },
            replaySurgeSensitivity = { ReplaySurgeSensitivity.LOW },
            replaySurgeCooldownSeconds = { 120 },
        )
        ReplayController.applyConfigUpdate(
            globalDurationSeconds = MonitorConfig.DEFAULT_REPLAY_DURATION_SECONDS,
            maxBufferBytes = MonitorConfig.DEFAULT_REPLAY_MAX_BUFFER_BYTES,
            autoSaveOnDanmakuSurge = true,
            surgeSensitivity = ReplaySurgeSensitivity.HIGH,
            surgeCooldownSeconds = 60,
        )
        ReplayController.configure()

        val manualEvent = ReplaySaveEvent.Saved(
            sessionKey = "bilibili:123",
            platform = PlatformId.BILIBILI,
            roomId = "123",
            streamerId = "s1",
            label = "测试主播",
            sessionDir = File("E:/rec/test"),
            file = File("E:/rec/test/session.mp4"),
            assFile = null,
            durationMillis = 60_000L,
            sizeBytes = 1024L,
            viaHotkey = true,
        )
        assertFalse(manualEvent.autoTriggered)
        val manualText = formatReplaySavedToastMessage(manualEvent)
        assertTrue(manualText.startsWith("已保存「测试主播」"))
        assertFalse(manualText.contains("弹幕激增"))

        val autoEvent = manualEvent.copy(
            viaHotkey = false,
            autoTriggered = true,
            triggerReason = "5 秒内 18 条弹幕，基线 6.0 倍",
        )
        val autoText = formatReplaySavedToastMessage(autoEvent)
        assertTrue(autoText.startsWith("弹幕激增！已自动保存「测试主播」"))
        assertTrue(autoText.contains("5 秒内 18 条弹幕，基线 6.0 倍"))
    }
}
