package com.liverec.desktop.replay

import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.GiftMeta
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.ReplaySurgeParams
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

    @Test
    fun `custom surge parameters override preset thresholds and hot update window length`() {
        val d = detector(sensitivity = ReplaySurgeSensitivity.LOW, cooldownSeconds = 30, warmupMillis = 20_000L)
        // 默认高门槛（5s / 14 条）：8 秒内分散 5 条绝不触发。
        val before = feedWindow(d, startMillis = 30_000L, count = 5, stepMillis = 1_800L, bufferedMillis = 40_000L)
        assertFalse(before.any { it is Decision.Triggered })

        // 热更新为自定义精细参数：10 秒短窗、5 条、1.5 倍。
        d.updateConfig(
            enabled = true,
            sensitivity = ReplaySurgeSensitivity.LOW,
            cooldownSeconds = 30,
            customEnabled = true,
            windowSeconds = 10,
            minBurstCount = 5,
            minMultiplier = 1.5,
        )
        val customBurst = feedWindow(d, startMillis = 50_000L, count = 5, stepMillis = 1_800L, bufferedMillis = 60_000L)
        val triggered = customBurst.filterIsInstance<Decision.Triggered>().single()
        assertEquals(10, triggered.windowSeconds)
        assertEquals(5, triggered.minBurstCount)
        assertTrue(triggered.effectiveBaselineRatePerSec > 0.0)
        assertTrue(triggered.requiredRatePerSec >= 0.5)

        // 关闭自定义恢复高门槛预设后，同样 6 条短窗不再触发。
        d.updateConfig(
            enabled = true,
            sensitivity = ReplaySurgeSensitivity.LOW,
            cooldownSeconds = 30,
            customEnabled = false,
            windowSeconds = 5,
            minBurstCount = 14,
            minMultiplier = 3.2,
        )
        val reverted = feedWindow(d, startMillis = 95_000L, count = 6, stepMillis = 200L, bufferedMillis = 100_000L)
        assertFalse(reverted.any { it is Decision.Triggered })
    }

    @Test
    fun `evaluatePostRollHeat resists rolling baseline inflation using frozen baseline and detects cooldown`() {
        val d = detector(sensitivity = ReplaySurgeSensitivity.BALANCED, cooldownSeconds = 60)
        // 建立稳定 4 条/秒 的热闹直播间基线（前 65 秒）。
        for (sec in 0 until 65) {
            feedWindow(d, startMillis = sec * 1_000L, count = 4, stepMillis = 200L, bufferedMillis = (sec + 1) * 1_000L)
        }
        // 第 70 秒爆发至 12 条/秒（5 秒 60 条），触发激增。
        val surge = feedWindow(d, startMillis = 70_000L, count = 60, stepMillis = 80L, bufferedMillis = 75_000L)
        val triggered = surge.filterIsInstance<Decision.Triggered>().single()
        assertTrue("稳态基线应接近 4/s，实际 ${triggered.baselineRatePerSec}", triggered.baselineRatePerSec in 3.0..5.0)
        assertTrue("触发门槛速率应接近 10/s，实际 ${triggered.requiredRatePerSec}", triggered.requiredRatePerSec >= 8.0)

        // 续录期间连续 25 秒保持 8 条/秒的高能刷屏（高于 4 * 1.5 = 6/s），
        // 即使长时间高能也必须依靠触发冻结基线持续判定为 isHot == true。
        for (sec in 75 until 100) {
            feedWindow(d, startMillis = sec * 1_000L, count = 8, stepMillis = 100L, bufferedMillis = 120_000L, savingCount = 1)
        }
        val stillHot = d.evaluatePostRollHeat(
            nowMediaMillis = 99_900L,
            frozenBaselineRatePerSec = triggered.baselineRatePerSec,
            triggerRequiredRatePerSec = triggered.requiredRatePerSec,
        )
        assertTrue("持续 8 条/秒应维持火爆延展：$stillHot", stillHot.isHot)
        assertTrue(stillHot.latestItemMediaMillis >= 99_000L)

        // 弹幕回落回平时 4 条/秒，维持 6 秒后必须判定回落（isHot == false）。
        for (sec in 100 until 106) {
            feedWindow(d, startMillis = sec * 1_000L, count = 4, stepMillis = 200L, bufferedMillis = 120_000L, savingCount = 1)
        }
        val cooledDown = d.evaluatePostRollHeat(
            nowMediaMillis = 105_900L,
            frozenBaselineRatePerSec = triggered.baselineRatePerSec,
            triggerRequiredRatePerSec = triggered.requiredRatePerSec,
        )
        assertFalse("回落到平时速率应判定不再火爆：$cooledDown", cooledDown.isHot)
    }

    @Test
    fun `constructor supports direct custom params`() {
        val d = ReplayDanmakuSurgeDetector(
            sessionPlatform = PlatformId.BILIBILI,
            sensitivity = ReplaySurgeSensitivity.LOW,
            warmupMillis = 10_000L,
            minBufferedMillis = 5_000L,
            customEnabled = true,
            customParams = ReplaySurgeParams(
                windowSeconds = 4,
                minBurstCount = 4,
                minMultiplier = 1.4,
            ),
        )
        val res = feedWindow(d, startMillis = 20_000L, count = 4, stepMillis = 500L, bufferedMillis = 25_000L)
        val triggered = res.filterIsInstance<Decision.Triggered>().single()
        assertEquals(4, triggered.windowSeconds)
        assertEquals(4, triggered.minBurstCount)
    }

    @Test
    fun `long 15s short window keeps non-zero baseline right after warmup without false trigger`() {
        val params = ReplaySurgeParams(
            windowSeconds = 15,
            minBurstCount = 10,
            minMultiplier = 2.0,
        )
        val d = ReplayDanmakuSurgeDetector(
            sessionPlatform = PlatformId.BILIBILI,
            sensitivity = ReplaySurgeSensitivity.BALANCED,
            cooldownSeconds = 60,
            warmupMillis = 20_000L,
            minBufferedMillis = 15_000L,
            customEnabled = true,
            customParams = params,
        )

        // 稳定 4 条/秒直播间：20s 预热刚结束时，历史跨度仅 5s (< 15s 短窗)，基线仍须通过 5s 子桶保持 ~4/s 不归零。
        for (sec in 0..30) {
            val decisions = feedWindow(
                detector = d,
                startMillis = sec * 1_000L,
                count = 4,
                stepMillis = 200L,
                bufferedMillis = (sec + 1) * 1_000L,
            )
            if (sec < 20) {
                assertTrue(decisions.all { it is Decision.Ignored && it.reason == IgnoreReason.WARMUP })
            } else {
                assertFalse("15s 长短窗稳态第 ${sec}s 不得误触发：$decisions", decisions.any { it is Decision.Triggered })
                if (sec == 20) {
                    val ignored = decisions.filterIsInstance<Decision.Ignored>()
                    assertTrue(ignored.all { it.reason == IgnoreReason.BELOW_BASELINE_RATIO })
                    assertTrue(
                        "预热刚结束基线不应归零：${ignored.map { it.baselineRatePerSec }}",
                        ignored.all { it.baselineRatePerSec in 3.0..5.0 },
                    )
                }
            }
        }

        // 采集器延迟启动（50s）时，15s 短窗生效采集预热自动提升为 15s + 5s = 20s，70s 结束时同样保住非零基线。
        d.markCollectorStarted(50_000L)
        for (sec in 50..75) {
            val decisions = feedWindow(
                detector = d,
                startMillis = sec * 1_000L,
                count = 4,
                stepMillis = 200L,
                bufferedMillis = (sec + 1) * 1_000L,
            )
            if (sec < 70) {
                assertTrue("15s 短窗采集预热须满 20s（第 ${sec}s）：$decisions", decisions.all {
                    it is Decision.Ignored && it.reason == IgnoreReason.WARMUP
                })
            } else {
                assertFalse("采集预热刚结束稳态第 ${sec}s 不得误触发：$decisions", decisions.any { it is Decision.Triggered })
                if (sec == 70) {
                    val ignored = decisions.filterIsInstance<Decision.Ignored>()
                    assertTrue(ignored.all { it.reason == IgnoreReason.BELOW_BASELINE_RATIO })
                    assertTrue(ignored.all { it.baselineRatePerSec in 3.0..5.0 })
                }
            }
        }

        // 显式传 0 预热且 0 < span < 5s 时，按区间均值估算基线（同样不得归零）。
        val zeroWarmup = ReplayDanmakuSurgeDetector(
            sessionPlatform = PlatformId.BILIBILI,
            warmupMillis = 0L,
            minCollectorWarmupMillis = 0L,
            minBufferedMillis = 0L,
            customEnabled = true,
            customParams = params,
        )
        for (sec in 0 until 17) {
            feedWindow(zeroWarmup, startMillis = sec * 1_000L, count = 4, stepMillis = 200L, savingCount = 1)
        }
        val shortSpanCheck = zeroWarmup.onDanmaku(chat(17_000L), bufferedMillis = 17_000L, savingCount = 0)
        assertTrue(shortSpanCheck is Decision.Ignored)
        val shortIgnored = shortSpanCheck as Decision.Ignored
        assertEquals(IgnoreReason.BELOW_BASELINE_RATIO, shortIgnored.reason)
        assertEquals(4.0, shortIgnored.baselineRatePerSec, 1e-6)
    }

    @Test
    fun `evaluatePostRollHeat clamps 15s window to 5s so residual peak does not falsely extend`() {
        val d = ReplayDanmakuSurgeDetector(
            sessionPlatform = PlatformId.BILIBILI,
            sensitivity = ReplaySurgeSensitivity.BALANCED,
            cooldownSeconds = 60,
            warmupMillis = 20_000L,
            minBufferedMillis = 15_000L,
            customEnabled = true,
            customParams = ReplaySurgeParams(
                windowSeconds = 15,
                minBurstCount = 18,
                minMultiplier = 2.0,
            ),
        )

        val surge = feedWindow(d, startMillis = 30_000L, count = 20, stepMillis = 100L, bufferedMillis = 35_000L)
        val triggered = surge.filterIsInstance<Decision.Triggered>().single()
        assertEquals(15, triggered.windowSeconds)
        assertEquals(18, triggered.minBurstCount)

        // 峰值在 31.9s 结束后，到 40s 时旧峰仍在 15s 窗口内，但已退出 5s 续录热度窗；仅 2 条零星弹幕不得借旧峰误延展。
        d.onDanmaku(chat(39_000L), bufferedMillis = 45_000L, savingCount = 1)
        d.onDanmaku(chat(40_000L), bufferedMillis = 45_000L, savingCount = 1)
        val stalePeakHeat = d.evaluatePostRollHeat(
            nowMediaMillis = 40_000L,
            frozenBaselineRatePerSec = triggered.baselineRatePerSec,
            triggerRequiredRatePerSec = triggered.requiredRatePerSec,
            windowMillisOverride = triggered.windowSeconds * 1_000L,
            minBurstCountOverride = triggered.minBurstCount,
        )
        assertEquals(2, stalePeakHeat.recentCount)
        assertEquals(3, stalePeakHeat.continueMinCount)
        assertFalse("15s 长短窗续录期零星弹幕不得借旧峰判定火爆：$stalePeakHeat", stalePeakHeat.isHot)

        // 若近 5 秒内真的出现新一轮刷屏（5 条），仍可正常维持火爆延展。
        feedWindow(d, startMillis = 41_000L, count = 5, stepMillis = 500L, bufferedMillis = 50_000L, savingCount = 1)
        val genuineHeat = d.evaluatePostRollHeat(
            nowMediaMillis = 44_500L,
            frozenBaselineRatePerSec = triggered.baselineRatePerSec,
            triggerRequiredRatePerSec = triggered.requiredRatePerSec,
            windowMillisOverride = triggered.windowSeconds * 1_000L,
            minBurstCountOverride = triggered.minBurstCount,
        )
        assertTrue("近 5 秒持续高热应判定火爆：$genuineHeat", genuineHeat.isHot)
    }

    @Test
    fun `evaluatePostRollHeat caps threshold below trigger required rate for low custom multiplier 1_2x`() {
        val d = ReplayDanmakuSurgeDetector(
            sessionPlatform = PlatformId.BILIBILI,
            sensitivity = ReplaySurgeSensitivity.BALANCED,
            cooldownSeconds = 60,
            warmupMillis = 20_000L,
            minBufferedMillis = 15_000L,
            customEnabled = true,
            customParams = ReplaySurgeParams(
                windowSeconds = 5,
                minBurstCount = 8,
                minMultiplier = 1.2,
            ),
        )

        // 建立稳定 4 条/秒基线（前 70 秒）。
        for (sec in 0 until 70) {
            feedWindow(d, startMillis = sec * 1_000L, count = 4, stepMillis = 200L, bufferedMillis = (sec + 1) * 1_000L, savingCount = 1)
        }
        // 在 70s 附近小幅爆发达到 1.2x（4.8 条/秒）即触发。
        val surge = feedWindow(d, startMillis = 70_000L, count = 12, stepMillis = 100L, bufferedMillis = 75_000L, savingCount = 0)
        val triggered = surge.filterIsInstance<Decision.Triggered>().single()
        assertEquals(4.0, triggered.baselineRatePerSec, 1e-6)
        assertEquals(4.8, triggered.requiredRatePerSec, 1e-6)

        // 续录期维持 4.6 条/秒（23 条/5s），虽然低于 4.0 * 1.5 = 6.0，但高于 4.8 * 0.9 = 4.32，不得发生门槛倒挂。
        feedWindow(d, startMillis = 75_000L, count = 23, stepMillis = 200L, bufferedMillis = 80_000L, savingCount = 1)
        val lowMultHeat = d.evaluatePostRollHeat(
            nowMediaMillis = 79_900L,
            frozenBaselineRatePerSec = triggered.baselineRatePerSec,
            triggerRequiredRatePerSec = triggered.requiredRatePerSec,
        )
        assertEquals(4.32, lowMultHeat.continueRateThreshold, 1e-6)
        assertTrue("续录门槛必须严格低于触发门槛", lowMultHeat.continueRateThreshold < triggered.requiredRatePerSec)
        assertTrue("1.2x 自定义倍率下 4.6 条/秒应维持火爆：$lowMultHeat", lowMultHeat.isHot)

        // 确认标准预设 2.5x 不受 0.9 上限影响（4.0 * 1.5 = 6.0 < 10.0 * 0.9 = 9.0）。
        val presetHeat = d.evaluatePostRollHeat(
            nowMediaMillis = 79_900L,
            frozenBaselineRatePerSec = 4.0,
            triggerRequiredRatePerSec = 10.0,
        )
        assertEquals(6.0, presetHeat.continueRateThreshold, 1e-6)
    }

    private fun smartDetector(
        platform: PlatformId? = PlatformId.BILIBILI,
        sensitivity: ReplaySurgeSensitivity = ReplaySurgeSensitivity.BALANCED,
        cooldownSeconds: Int = 60,
        warmupMillis: Long = 20_000L,
        minBufferedMillis: Long = 15_000L,
        customEnabled: Boolean = false,
        customParams: ReplaySurgeParams = sensitivity.defaultParams,
    ) = ReplayDanmakuSurgeDetector(
        sessionPlatform = platform,
        enabled = true,
        sensitivity = sensitivity,
        cooldownSeconds = cooldownSeconds,
        warmupMillis = warmupMillis,
        minBufferedMillis = minBufferedMillis,
        customEnabled = customEnabled,
        customParams = customParams,
        smartScoringEnabled = true,
    )

    private fun paidGoldGift(
        atMillis: Long,
        totalCoin: Int,
        uid: Long = 88L,
        guardLevel: Int = 0,
        kind: DanmakuKind = DanmakuKind.GIFT,
    ) = DanmakuItem(
        atMillis = atMillis,
        text = if (guardLevel > 0) "开通舰长" else "金瓜子礼物",
        user = "vip-$uid",
        uid = uid,
        kind = kind,
        price = totalCoin / 1_000,
        gift = GiftMeta(
            sourcePlatform = "bilibili",
            giftId = 100,
            giftName = if (guardLevel > 0) "舰长" else "金瓜子礼物",
            count = 1,
            coinType = "gold",
            totalCoin = totalCoin,
            guardLevel = guardLevel,
        ),
    )

    private fun freeSilverGift(atMillis: Long, uid: Long = 77L) = DanmakuItem(
        atMillis = atMillis,
        text = "小心心 ×1",
        user = "fan-$uid",
        uid = uid,
        kind = DanmakuKind.GIFT,
        price = 0,
        gift = GiftMeta(
            sourcePlatform = "bilibili",
            giftId = 2,
            giftName = "小心心",
            count = 1,
            coinType = "silver",
            totalCoin = 0,
        ),
    )

    @Test
    fun `smart scoring blocks single viewer spam via unique viewer gate and 2-vote cap`() {
        val d = smartDetector(sensitivity = ReplaySurgeSensitivity.BALANCED)
        // 单人连发 12 条不同文案，触及条数门槛后必须被 INSUFFICIENT_UNIQUE_VIEWERS 拦截。
        val singleSpam = (0 until 12).map { i ->
            d.onDanmaku(
                item = chat(30_000L + i * 100L, text = "单人刷屏第${i}句", uid = 1L),
                bufferedMillis = 40_000L,
            )
        }
        assertFalse("单人复读机绝不能触发自动回放", singleSpam.any { it is Decision.Triggered })
        assertEquals(
            IgnoreReason.INSUFFICIENT_UNIQUE_VIEWERS,
            (singleSpam.last() as Decision.Ignored).reason,
        )

        // 4 名普通观众各发 1 条（4 分）+ 1 名刷屏者发 10 条（截顶最多 2 票 = 2 分）-> 共 5 名独立观众但总分仅 6.0 < 8.0。
        val d2 = smartDetector(sensitivity = ReplaySurgeSensitivity.BALANCED)
        val mixed = buildList {
            for (u in 1..4) {
                add(d2.onDanmaku(chat(30_000L + u * 50L, text = "正常聊$u", uid = u.toLong()), bufferedMillis = 40_000L))
            }
            for (k in 0 until 10) {
                add(d2.onDanmaku(chat(30_500L + k * 50L, text = "刷屏句$k", uid = 999L), bufferedMillis = 40_000L))
            }
        }
        assertFalse("单人 2 票截顶应防止 1 名刷屏者抬高总分误触", mixed.any { it is Decision.Triggered })
        assertEquals(
            IgnoreReason.BELOW_ABSOLUTE_THRESHOLD,
            (mixed.last() as Decision.Ignored).reason,
        )
    }

    @Test
    fun `smart scoring never merges Douyin masked sentinel uid 111111L across anonymous or nicknamed viewers`() {
        // 场景 A：抖音全匿名（uid=111111L 且昵称带 *）-> 识别为匿名观众，不误合并，正常触发。
        val anonDouyin = smartDetector(platform = PlatformId.DOUYIN, sensitivity = ReplaySurgeSensitivity.BALANCED)
        val anonDecisions = (0 until 8).map { i ->
            anonDouyin.onDanmaku(
                item = DanmakuItem(
                    atMillis = 30_000L + i * 150L,
                    text = "这波操作第${i}句",
                    user = "抖***友",
                    uid = ReplayDanmakuSurgeDetector.DOUYIN_MASKED_UID,
                    kind = DanmakuKind.CHAT,
                ),
                bufferedMillis = 40_000L,
            )
        }
        assertEquals("抖音匿名哨兵不得误合并为单人", 1, anonDecisions.count { it is Decision.Triggered })

        // 场景 B：抖音 uid=111111L 但带真实未打码昵称 -> 降级为弱昵称去重，不同观众正常触发。
        val namedDouyin = smartDetector(platform = PlatformId.DOUYIN, sensitivity = ReplaySurgeSensitivity.BALANCED)
        val namedDecisions = (0 until 8).map { i ->
            namedDouyin.onDanmaku(
                item = DanmakuItem(
                    atMillis = 30_000L + i * 150L,
                    text = "普通发言$i",
                    user = "抖音观众$i",
                    uid = ReplayDanmakuSurgeDetector.DOUYIN_MASKED_UID,
                    kind = DanmakuKind.CHAT,
                ),
                bufferedMillis = 40_000L,
            )
        }
        val triggered = namedDecisions.filterIsInstance<Decision.Triggered>().single()
        assertEquals(8, triggered.uniqueViewerCount)

        // 场景 C：抖音 uid=111111L 且同一个真实昵称连刷 10 条 -> 弱昵称身份成功拦截单人刷屏。
        val spamDouyin = smartDetector(platform = PlatformId.DOUYIN, sensitivity = ReplaySurgeSensitivity.BALANCED)
        val spamDecisions = (0 until 10).map { i ->
            spamDouyin.onDanmaku(
                item = DanmakuItem(
                    atMillis = 30_000L + i * 150L,
                    text = "刷屏消息$i",
                    user = "复读机本人",
                    uid = ReplayDanmakuSurgeDetector.DOUYIN_MASKED_UID,
                    kind = DanmakuKind.CHAT,
                ),
                bufferedMillis = 40_000L,
            )
        }
        assertFalse(spamDecisions.any { it is Decision.Triggered })
        assertEquals(IgnoreReason.INSUFFICIENT_UNIQUE_VIEWERS, (spamDecisions.last() as Decision.Ignored).reason)
    }

    @Test
    fun `smart scoring safely falls back when Bilibili room is anonymous with uid 0 and masked names`() {
        val d = smartDetector(platform = PlatformId.BILIBILI, sensitivity = ReplaySurgeSensitivity.BALANCED)
        val maskedNames = listOf("a***b", "***", "*", "用户*1", "", "x")
        val decisions = (0 until 8).map { i ->
            d.onDanmaku(
                item = DanmakuItem(
                    atMillis = 30_000L + i * 150L,
                    text = "高能发言$i",
                    user = maskedNames[i % maskedNames.size],
                    uid = 0L,
                    kind = DanmakuKind.CHAT,
                ),
                bufferedMillis = 40_000L,
            )
        }
        val triggered = decisions.filterIsInstance<Decision.Triggered>().single()
        assertEquals(0, triggered.uniqueViewerCount)
        assertEquals(8, triggered.burstCount)
    }

    @Test
    fun `smart scoring skips 80 percent lottery chant while allowing high-energy emotion bursts`() {
        // 80% 抽奖口令（10 名不同观众中 8 人发同一非情绪口令，含大小写与空白差异）-> SPAM_CHANT 拦截。
        val lottery = smartDetector(sensitivity = ReplaySurgeSensitivity.BALANCED)
        val chantTexts = listOf(
            "参与抽奖", "  参与抽奖 ", "参与抽奖", "参与抽奖",
            "参与抽奖", "参与抽奖", "参与抽奖", "参与抽奖",
            "路过看看", "来了来了",
        )
        val lotteryDecisions = chantTexts.mapIndexed { i, text ->
            lottery.onDanmaku(chat(30_000L + i * 120L, text = text, uid = (i + 1).toLong()), bufferedMillis = 40_000L)
        }
        assertFalse("抽奖口令刷屏不得触发自动回放", lotteryDecisions.any { it is Decision.Triggered })
        assertEquals(IgnoreReason.SPAM_CHANT, (lotteryDecisions.last() as Decision.Ignored).reason)

        // 80%+ 同文高能情绪词（666 / ？？？ / 哈哈哈 / 草）均属于豁免高能反应，必须正常触发。
        for (emotionText in listOf("666", "？？？", "哈哈哈", "草")) {
            val d = smartDetector(sensitivity = ReplaySurgeSensitivity.BALANCED)
            val decisions = (0 until 8).map { i ->
                d.onDanmaku(chat(30_000L + i * 120L, text = emotionText, uid = (i + 1).toLong()), bufferedMillis = 40_000L)
            }
            assertEquals("高能情绪刷屏「$emotionText」应正常触发", 1, decisions.count { it is Decision.Triggered })
        }
    }

    @Test
    fun `smart scoring boosts high-energy emotion chat without false boosting ordinary words`() {
        // 6 名不同观众发普通文本（含易误伤词「草莓」「rainbow」）-> 6.0 < 8.0 不触发。
        val neutral = smartDetector(sensitivity = ReplaySurgeSensitivity.BALANCED)
        val neutralWords = listOf("草莓好吃", "rainbow", "今天天气不错", "慢慢打", "看看装备", "喝口水")
        val neutralRes = neutralWords.mapIndexed { i, word ->
            neutral.onDanmaku(chat(30_000L + i * 150L, text = word, uid = (i + 1).toLong()), bufferedMillis = 40_000L)
        }
        assertTrue(neutralRes.all { it is Decision.Ignored && it.reason == IgnoreReason.BELOW_ABSOLUTE_THRESHOLD })

        // 6 名不同观众发高能情绪词 -> 6 * 1.35 = 8.1 >= 8.0，成功触发并产出丰富指标。
        val emotion = smartDetector(sensitivity = ReplaySurgeSensitivity.BALANCED)
        val emotionWords = listOf("卧槽", "太nb了", "??", "草草草", "笑死", "绝了!!")
        val emotionRes = emotionWords.mapIndexed { i, word ->
            emotion.onDanmaku(chat(30_000L + i * 150L, text = word, uid = (i + 1).toLong()), bufferedMillis = 40_000L)
        }
        val triggered = emotionRes.filterIsInstance<Decision.Triggered>().single()
        assertEquals(6, triggered.burstCount)
        assertEquals(6, triggered.uniqueViewerCount)
        assertEquals(8.1, triggered.weightedBurstScore, 1e-6)
        assertTrue("highlightScore 应不小于 ratio", triggered.highlightScore >= triggered.ratio)
    }

    @Test
    fun `smart scoring weights paid gold gifts guards and super chats while rejecting free silver and micro combos`() {
        val d = smartDetector(platform = PlatformId.BILIBILI, sensitivity = ReplaySurgeSensitivity.BALANCED)

        // 免费银瓜子、0.1 元小额金瓜子、4.9 元未达标礼物、无元数据的普通 MEMBER 全部拒收。
        assertEquals(
            IgnoreReason.NON_SURGE_KIND,
            (d.onDanmaku(freeSilverGift(25_000L, uid = 1L), bufferedMillis = 30_000L) as Decision.Ignored).reason,
        )
        assertEquals(
            IgnoreReason.NON_SURGE_KIND,
            (d.onDanmaku(paidGoldGift(25_100L, totalCoin = 100, uid = 2L), bufferedMillis = 30_000L) as Decision.Ignored).reason,
        )
        assertEquals(
            IgnoreReason.NON_SURGE_KIND,
            (d.onDanmaku(paidGoldGift(25_200L, totalCoin = 4_900, uid = 3L), bufferedMillis = 30_000L) as Decision.Ignored).reason,
        )
        assertEquals(
            IgnoreReason.NON_SURGE_KIND,
            (
                d.onDanmaku(
                    DanmakuItem(25_300L, "开通舰长", "vip", 4L, DanmakuKind.MEMBER, gift = null),
                    bufferedMillis = 30_000L,
                ) as Decision.Ignored
                ).reason,
        )

        // 校验付费分档权重：5元(1.5) + 10元(2.0) + 50元(2.8) + 舰长(2.8) = 9.1 >= 8.0，4 位独立观众触发！
        assertTrue(d.onDanmaku(paidGoldGift(30_000L, totalCoin = 5_000, uid = 11L), bufferedMillis = 35_000L) is Decision.Ignored)
        assertTrue(d.onDanmaku(paidGoldGift(30_200L, totalCoin = 10_000, uid = 12L), bufferedMillis = 35_000L) is Decision.Ignored)
        assertTrue(d.onDanmaku(paidGoldGift(30_400L, totalCoin = 50_000, uid = 13L), bufferedMillis = 35_000L) is Decision.Ignored)
        val guardRes = d.onDanmaku(
            paidGoldGift(30_600L, totalCoin = 198_000, uid = 14L, guardLevel = 3, kind = DanmakuKind.MEMBER),
            bufferedMillis = 35_000L,
        )
        val triggered = guardRes as Decision.Triggered
        assertEquals(4, triggered.burstCount)
        assertEquals(4, triggered.uniqueViewerCount)
        assertEquals(9.1, triggered.weightedBurstScore, 1e-6)
        assertTrue("高价值付费事件应提升 highlightScore", triggered.highlightScore > triggered.ratio)

        // 大额 SC 权重 >= 4.0 时独立观众门槛放宽为至少 2 人：2 人各发 1 条 100 元 SC(3.0) + 1 条普通聊天(1.0) = 8.0 触发！
        val scDetector = smartDetector(sensitivity = ReplaySurgeSensitivity.BALANCED)
        assertTrue(scDetector.onDanmaku(superChat(30_000L, price = 100).copy(uid = 201L, user = "whale1"), 35_000L) is Decision.Ignored)
        assertTrue(scDetector.onDanmaku(chat(30_100L, text = "大气", uid = 201L), 35_000L) is Decision.Ignored)
        assertTrue(scDetector.onDanmaku(superChat(30_200L, price = 100).copy(uid = 202L, user = "whale2"), 35_000L) is Decision.Ignored)
        val scTriggered = scDetector.onDanmaku(chat(30_300L, text = "老板大气", uid = 202L), 35_000L) as Decision.Triggered
        assertEquals(2, scTriggered.uniqueViewerCount)
        assertEquals(8.0, scTriggered.weightedBurstScore, 1e-6)

        // 若仅 1 人连刷大额 SC，仍不满足至少 2 人门槛。
        val soloWhale = smartDetector(sensitivity = ReplaySurgeSensitivity.HIGH)
        soloWhale.onDanmaku(superChat(30_000L, price = 100).copy(uid = 301L, user = "solo"), 35_000L)
        val secondSc = soloWhale.onDanmaku(superChat(30_200L, price = 100).copy(uid = 301L, user = "solo"), 35_000L)
        assertEquals(IgnoreReason.INSUFFICIENT_UNIQUE_VIEWERS, (secondSc as Decision.Ignored).reason)
    }

    @Test
    fun `smart scoring steady emotion room stays calibrated at low 1_2x multiplier without false triggers`() {
        val d = smartDetector(
            sensitivity = ReplaySurgeSensitivity.BALANCED,
            customEnabled = true,
            customParams = ReplaySurgeParams(
                windowSeconds = 5,
                minBurstCount = 8,
                minMultiplier = 1.2,
            ),
        )
        // 连续 65 秒每秒 4 名不同观众发 "666"：历史基线与短窗同为加权口径（4 * 1.35 = 5.4/s），稳态倍率约 1.0x 绝不误触。
        var nextUid = 1L
        for (sec in 0 until 65) {
            for (k in 0 until 4) {
                val res = d.onDanmaku(
                    item = chat(sec * 1_000L + k * 200L, text = "666", uid = nextUid++),
                    bufferedMillis = (sec + 1) * 1_000L,
                )
                if (sec >= 20) {
                    assertFalse("稳态 666 房间第 ${sec}s 不应在 1.2x 倍率下误触：$res", res is Decision.Triggered)
                }
            }
        }

        // 真正爆发（5 秒内涌入 35 名不同观众发 "卧槽" -> ~9.45/s >= 5.4 * 1.2 = 6.48/s）立刻触发。
        val realSurge = (0 until 35).map { i ->
            d.onDanmaku(
                item = chat(66_000L + i * 100L, text = "卧槽", uid = nextUid++),
                bufferedMillis = 70_000L,
            )
        }
        val triggered = realSurge.filterIsInstance<Decision.Triggered>().single()
        assertEquals(5.4, triggered.baselineRatePerSec, 1e-6)
        assertTrue(triggered.ratio >= 1.2)
    }

    @Test
    fun `updateConfig 9-arg overload toggles smartScoringEnabled and legacy overloads preserve it`() {
        val d = detector(platform = PlatformId.BILIBILI, sensitivity = ReplaySurgeSensitivity.BALANCED)
        val gold10 = paidGoldGift(30_000L, totalCoin = 10_000, uid = 50L)
        assertFalse("默认关闭智能评分时付费礼物横幅不准入", d.isSurgeEligible(gold10))

        d.updateConfig(
            enabled = true,
            sensitivity = ReplaySurgeSensitivity.BALANCED,
            cooldownSeconds = 60,
            customEnabled = false,
            windowSeconds = 5,
            minBurstCount = 8,
            minMultiplier = 2.5,
            smartScoringEnabled = true,
        )
        assertTrue("开启智能评分后高价值付费金瓜子应准入", d.isSurgeEligible(gold10))

        // 调用 3 参旧重载不应意外把 smartScoringEnabled 重置回 false。
        d.updateConfig(enabled = true, sensitivity = ReplaySurgeSensitivity.HIGH, cooldownSeconds = 30)
        assertTrue("3 参 updateConfig 应保留 smartScoringEnabled 状态", d.isSurgeEligible(gold10))
    }

    private fun setBalancedSmartScoring(detector: ReplayDanmakuSurgeDetector, enabled: Boolean) {
        val sensitivity = ReplaySurgeSensitivity.BALANCED
        val params = sensitivity.defaultParams
        detector.updateConfig(
            enabled = true,
            sensitivity = sensitivity,
            cooldownSeconds = 60,
            customEnabled = false,
            windowSeconds = params.windowSeconds,
            minBurstCount = params.minBurstCount,
            minMultiplier = params.minMultiplier,
            smartScoringEnabled = enabled,
        )
    }

    @Test
    fun `smart post-roll rejects one viewer even if their top two paid votes meet the volume threshold`() {
        val d = smartDetector()
        repeat(8) { i ->
            d.onDanmaku(superChat(30_000L + i * 100L, price = 100), bufferedMillis = 40_000L, savingCount = 1)
        }

        val heat = d.evaluatePostRollHeat(31_000L, frozenBaselineRatePerSec = 0.0, triggerRequiredRatePerSec = 1.6)
        assertFalse(heat.isHot)
        assertEquals(0, heat.recentCount)
        assertEquals(0.0, heat.recentRatePerSec, 1e-6)
    }

    @Test
    fun `smart post-roll rejects a normalized lottery chant at exactly 80 percent`() {
        val d = smartDetector()
        val texts = List(8) { if (it % 2 == 0) "JOIN" else " join " } + listOf("路过", "来了")
        texts.forEachIndexed { i, text ->
            d.onDanmaku(chat(30_000L + i * 100L, text, uid = (i + 1).toLong()), 40_000L, savingCount = 1)
        }

        val heat = d.evaluatePostRollHeat(31_000L, frozenBaselineRatePerSec = 0.0, triggerRequiredRatePerSec = 1.6)
        assertFalse(heat.isHot)
        assertEquals(0, heat.recentCount)
        assertEquals(0.0, heat.recentRatePerSec, 1e-6)
    }

    @Test
    fun `post-roll can keep the trigger scoring mode through live config toggles`() {
        val d = smartDetector()
        val trigger = feedWindow(d, startMillis = 30_000L, count = 6).filterIsInstance<Decision.Triggered>().single()
        assertTrue(trigger.smartScoringEnabled)

        setBalancedSmartScoring(d, enabled = false)
        repeat(10) { i ->
            d.onDanmaku(chat(40_000L + i * 100L, "1", uid = (i + 1).toLong()), 45_000L, savingCount = 1)
        }
        fun heat(useSmartScoring: Boolean? = null) = d.evaluatePostRollHeat(
            nowMediaMillis = 41_000L,
            frozenBaselineRatePerSec = trigger.baselineRatePerSec,
            triggerRequiredRatePerSec = trigger.requiredRatePerSec,
            useSmartScoring = useSmartScoring,
        )

        val currentLegacyHeat = heat()
        assertTrue(currentLegacyHeat.isHot)
        assertEquals(2.0, currentLegacyHeat.recentRatePerSec, 1e-6)
        val frozenSmartHeat = heat(useSmartScoring = trigger.smartScoringEnabled)
        assertFalse(frozenSmartHeat.isHot)
        assertEquals(0.0, frozenSmartHeat.recentRatePerSec, 1e-6)

        setBalancedSmartScoring(d, enabled = true)
        assertEquals(frozenSmartHeat, heat())
        assertEquals(currentLegacyHeat, heat(useSmartScoring = false))
    }

    @Test
    fun `smart post-roll requires capped volume rather than allowing raw count to keep it hot`() {
        val d = smartDetector()
        repeat(6) { i ->
            d.onDanmaku(chat(30_000L + i * 100L, "不同的话$i"), 40_000L, savingCount = 1)
        }
        d.onDanmaku(chat(30_900L, "另一位观众", uid = 2L), 40_000L, savingCount = 1)

        // 两人实际只贡献 3 票，0.6 分/秒超过速率门槛，但未达到最少 4 分。
        val belowVolume = d.evaluatePostRollHeat(31_000L, frozenBaselineRatePerSec = 0.0, triggerRequiredRatePerSec = 1.0)
        assertFalse(belowVolume.isHot)
        assertEquals(0.6, belowVolume.recentRatePerSec, 1e-6)

        d.onDanmaku(chat(31_100L, "再发一句", uid = 2L), 40_000L, savingCount = 1)
        val hot = d.evaluatePostRollHeat(31_200L, frozenBaselineRatePerSec = 0.0, triggerRequiredRatePerSec = 1.0)
        assertTrue(hot.isHot)
        assertEquals(0.8, hot.recentRatePerSec, 1e-6)
    }

    @Test
    fun `legacy short window ignores smart-only paid history after hot disable`() {
        val d = smartDetector()
        repeat(4) { i ->
            d.onDanmaku(paidGoldGift(30_000L, 10_000, uid = 101L + i), 40_000L, savingCount = 1)
            d.onDanmaku(
                paidGoldGift(30_000L, 198_000, uid = 201L + i, guardLevel = 3, kind = DanmakuKind.MEMBER),
                40_000L,
                savingCount = 1,
            )
        }
        setBalancedSmartScoring(d, enabled = false)

        val first = d.onDanmaku(chat(31_000L), 40_000L)
        assertTrue("历史礼物和舰长不能触发传统检测：$first", first is Decision.Ignored)
        assertEquals(IgnoreReason.BELOW_ABSOLUTE_THRESHOLD, (first as Decision.Ignored).reason)
        assertEquals(1, first.burstCount)

        val remaining = (2L..8L).map { uid -> d.onDanmaku(chat(31_000L, uid = uid), 40_000L) }
        val triggered = remaining.filterIsInstance<Decision.Triggered>().single()
        assertFalse(triggered.smartScoringEnabled)
        assertEquals(8, triggered.burstCount)
        assertEquals(8, triggered.uniqueViewerCount)
    }

    @Test
    fun `legacy post-roll ignores smart-only gifts and restores their scores when smart mode returns`() {
        val d = smartDetector()
        d.onDanmaku(superChat(30_000L, price = 100), 40_000L, savingCount = 1)
        d.onDanmaku(paidGoldGift(31_000L, 10_000), 40_000L, savingCount = 1)
        d.onDanmaku(paidGoldGift(32_000L, 198_000, uid = 89L, guardLevel = 3, kind = DanmakuKind.MEMBER), 40_000L, savingCount = 1)
        val smart = d.evaluatePostRollHeat(33_000L, 0.0, 1.6)
        assertTrue(smart.isHot)

        setBalancedSmartScoring(d, enabled = false)
        val legacy = d.evaluatePostRollHeat(33_000L, 0.0, 1.6)
        assertEquals(1, legacy.recentCount)
        assertEquals(0.2, legacy.recentRatePerSec, 1e-6)
        assertEquals(30_000L, legacy.latestItemMediaMillis)
        assertFalse(legacy.isHot)

        setBalancedSmartScoring(d, enabled = true)
        assertEquals(smart, d.evaluatePostRollHeat(33_000L, 0.0, 1.6))
    }

    @Test
    fun `legacy baseline ignores smart-only paid history in both partial spans and full buckets`() {
        for (burstAt in listOf(8_000L, 30_000L)) {
            val d = smartDetector(warmupMillis = 0L)
            for (oldTime in 0L until (burstAt - 5_000L) step 500L) {
                d.onDanmaku(paidGoldGift(oldTime, 10_000), 40_000L, savingCount = 1)
            }
            setBalancedSmartScoring(d, enabled = false)

            val decisions = feedWindow(d, startMillis = burstAt, count = 8, stepMillis = 0L)
            val last = decisions.last()
            assertTrue("历史礼物不能抬高 ${burstAt}ms 处的传统基线：$last", last is Decision.Triggered)
            assertEquals(0.0, (last as Decision.Triggered).baselineRatePerSec, 1e-6)
        }
    }

    @Test
    fun `smart LOW accepts a 14-chat burst from four known viewers and seven anonymous viewers`() {
        val d = smartDetector(sensitivity = ReplaySurgeSensitivity.LOW)
        val known = List(7) { i -> chat(30_000L + i * 100L, "实名发言$i", uid = (i % 4 + 1).toLong()) }
        val anonymous = List(7) { i -> chat(30_700L + i * 100L, "匿名发言$i", uid = 0L).copy(user = "***") }
        val decisions = (known + anonymous).map { d.onDanmaku(it, bufferedMillis = 40_000L) }

        val last = decisions.last()
        assertTrue("半匿名场景不应要求 6 名可识别观众：$last", last is Decision.Triggered)
        val triggered = last as Decision.Triggered
        assertEquals(4, triggered.uniqueViewerCount)
        assertEquals(14.0, triggered.weightedBurstScore, 1e-6)
    }

    @Test
    fun `cold room with low minBurstCount and high multiplier triggers without legacy baseline floor barrier`() {
        val params = ReplaySurgeParams(windowSeconds = 5, minBurstCount = 4, minMultiplier = 3.0)

        // 场景 A：0 基线极冷清房间，5 秒来 4 条（0.8/s）即达标触发（旧版保底 0.30*3.0=0.90/s 会误拦）。
        val zeroBase = ReplayDanmakuSurgeDetector(
            sessionPlatform = PlatformId.BILIBILI,
            cooldownSeconds = 60,
            warmupMillis = 20_000L,
            minBufferedMillis = 15_000L,
            customEnabled = true,
            customParams = params,
        )
        val zeroTrigger = feedWindow(zeroBase, startMillis = 30_000L, count = 4, stepMillis = 300L, bufferedMillis = 35_000L)
            .filterIsInstance<Decision.Triggered>()
            .single()
        assertEquals(4, zeroTrigger.burstCount)
        assertEquals(0.0, zeroTrigger.baselineRatePerSec, 1e-6)
        assertTrue(zeroTrigger.effectiveBaselineRatePerSec > 0.0 && zeroTrigger.effectiveBaselineRatePerSec.isFinite())
        assertTrue(zeroTrigger.ratio >= 3.0 && zeroTrigger.ratio.isFinite())
        assertTrue(zeroTrigger.highlightScore >= 3.0 && zeroTrigger.highlightScore.isFinite())

        // 场景 B：极低基线房间（每 10 秒仅 1 条 = 0.10/s），短窗来 4 条（0.80/s >= 0.30/s）同样顺利触发。
        val sparseBase = ReplayDanmakuSurgeDetector(
            sessionPlatform = PlatformId.BILIBILI,
            cooldownSeconds = 60,
            warmupMillis = 20_000L,
            minBufferedMillis = 15_000L,
            customEnabled = true,
            customParams = params,
        )
        for (sec in listOf(0L, 10L, 20L, 30L, 40L, 50L)) {
            sparseBase.onDanmaku(chat(sec * 1_000L, uid = sec + 1L), bufferedMillis = (sec + 1L) * 1_000L)
        }
        val sparseTrigger = feedWindow(sparseBase, startMillis = 60_000L, count = 4, stepMillis = 250L, bufferedMillis = 65_000L)
            .filterIsInstance<Decision.Triggered>()
            .single()
        assertTrue(sparseTrigger.baselineRatePerSec in 0.05..0.15)
        assertTrue(sparseTrigger.ratio >= 3.0 && sparseTrigger.ratio.isFinite())
        assertTrue(sparseTrigger.effectiveBaselineRatePerSec > 0.0)
    }

    @Test
    fun `busy room with low minBurstCount still blocks mild ripples using live baseline multiplier`() {
        val params = ReplaySurgeParams(windowSeconds = 5, minBurstCount = 4, minMultiplier = 3.0)
        val d = ReplayDanmakuSurgeDetector(
            sessionPlatform = PlatformId.BILIBILI,
            cooldownSeconds = 60,
            warmupMillis = 20_000L,
            minBufferedMillis = 15_000L,
            customEnabled = true,
            customParams = params,
        )
        // 建立 4.0 条/秒热闹基线：minBurstCount=4 虽然很低，但倍率 3.0 要求短窗需达到 12.0 条/秒（60 条/5s）。
        for (sec in 0 until 65) {
            feedWindow(d, startMillis = sec * 1_000L, count = 4, stepMillis = 200L, bufferedMillis = (sec + 1) * 1_000L)
        }
        // 温和波动（8 条/秒 = 40 条/5s，2.0x < 3.0x）必须被基线倍率拦截。
        val mildWave = feedWindow(d, startMillis = 68_000L, count = 20, stepMillis = 100L, bufferedMillis = 72_000L)
        assertFalse(mildWave.any { it is Decision.Triggered })

        // 冷却外真实爆发（14 条/秒 = 70 条/5s，3.5x >= 3.0x）正常触发。
        val realBurst = feedWindow(d, startMillis = 80_000L, count = 70, stepMillis = 50L, bufferedMillis = 85_000L)
        val triggered = realBurst.filterIsInstance<Decision.Triggered>().single()
        assertTrue(triggered.ratio >= 3.0)
        assertEquals(triggered.baselineRatePerSec, triggered.effectiveBaselineRatePerSec, 0.2)
    }
}
