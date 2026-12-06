package com.liverec.desktop.replay

import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.ReplaySurgeSensitivity
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.Flv
import com.liverec.desktop.recorder.FlvTag
import com.liverec.desktop.replay.ReplayDanmakuSurgeDetector.Decision
import com.liverec.desktop.replay.ReplayDanmakuSurgeDetector.IgnoreReason
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ReplaySurgePostRollTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun avcConfig() = FlvTag(Flv.TAG_VIDEO, 0, byteArrayOf(0x17, 0, 0, 0, 0, 1))
    private fun keyFrame() = FlvTag(Flv.TAG_VIDEO, 0, byteArrayOf(0x17, 1, 0, 0, 0, 0x65))
    private fun chat(atMillis: Long, text: String = "666", uid: Long = 1L) = DanmakuItem(
        atMillis = atMillis,
        text = text,
        user = "u-$uid",
        uid = uid,
        kind = DanmakuKind.CHAT,
    )

    private fun feedVideoRange(buffer: ReplayChunkBuffer, startMs: Long, endMs: Long, stepMs: Long = 1_000L) {
        var ts = startMs
        while (ts <= endMs) {
            buffer.onTag(keyFrame(), ts, 100_000L + ts)
            ts += stepMs
        }
    }

    private fun triggerSurge(
        detector: ReplayDanmakuSurgeDetector,
        danmakuBuffer: ReplayDanmakuBuffer,
        atStartMs: Long,
        count: Int = 10,
        stepMs: Long = 150L,
        bufferedMillis: Long = 40_000L,
    ): Decision.Triggered {
        var triggered: Decision.Triggered? = null
        for (i in 0 until count) {
            val item = chat(atStartMs + i * stepMs, text = "surge-$i", uid = (i + 1).toLong())
            danmakuBuffer.append(item)
            val decision = detector.onDanmaku(
                item = item,
                bufferedMillis = bufferedMillis,
                isBuffering = true,
                savingCount = 0,
                targetWindowMillis = 120_000L,
            )
            if (decision is Decision.Triggered && triggered == null) {
                triggered = decision
            }
        }
        return checkNotNull(triggered) { "预期在 $atStartMs 附近触发弹幕激增" }
    }

    @Test
    fun `base post-roll without smart extend captures pre plus post and seals right at postSeconds`() {
        val dir = temp.newFolder()
        // 故意设小缓冲窗口（15s），验证双缓冲 Pin 防止激增前 20s 内容在续录期被顶掉。
        val videoBuffer = ReplayChunkBuffer(dir, windowMillis = 15_000L, targetChunkMillis = 1_000L)
        val dmBuffer = ReplayDanmakuBuffer(windowMillis = 15_000L, sessionPlatform = PlatformId.BILIBILI)
        val detector = ReplayDanmakuSurgeDetector(
            sessionPlatform = PlatformId.BILIBILI,
            sensitivity = ReplaySurgeSensitivity.BALANCED,
            cooldownSeconds = 60,
            warmupMillis = 20_000L,
            minBufferedMillis = 15_000L,
        )

        videoBuffer.onTag(avcConfig(), 0L, 100_000L)
        feedVideoRange(videoBuffer, 0L, 40_000L)
        dmBuffer.append(chat(25_000L, text = "pre-roll-chat"))

        val trigger = triggerSurge(detector, dmBuffer, atStartMs = 39_000L, count = 10, stepMs = 100L)
        val policy = SurgePostRollPolicy(preSeconds = 20, postSeconds = 15, smartExtend = false, maxPostSeconds = 60)
        val preRollMillis = policy.resolvePreRollMillis(targetWindowMillis = 120_000L)
        val videoCap = checkNotNull(videoBuffer.beginPinnedCapture(preRollMillis))
        val dmCap = dmBuffer.beginPinnedCapture(videoCap.startOutTs)
        val session = SurgePostRollSession(
            videoCapture = videoCap,
            danmakuCapture = dmCap,
            trigger = trigger,
            preRollMillis = preRollMillis,
            postMillis = policy.postMillis,
            smartExtend = policy.smartExtend,
            maxPostMillis = policy.maxPostMillis,
            startedWallMillis = 100_000L + trigger.atMediaMillis,
        )

        // 即使续录期弹幕一直火爆，关闭智能延展也必须在到达 postSeconds 时准时封口。
        var sealedAt: Long? = null
        var sealReason: SurgeSealReason? = null
        for (offsetSec in 1..20) {
            val nowMedia = trigger.atMediaMillis + offsetSec * 1_000L
            videoBuffer.onTag(keyFrame(), nowMedia, 100_000L + nowMedia)
            repeat(5) { j ->
                val item = chat(nowMedia - 200L + j * 40L, text = "hot-$offsetSec-$j")
                dmBuffer.append(item)
                detector.onDanmaku(item, bufferedMillis = 40_000L, savingCount = 1)
            }
            val tick = session.evaluateTick(
                nowMediaMillis = nowMedia,
                nowWallMillis = 100_000L + nowMedia,
                streamActive = true,
                surgeDetector = detector,
            )
            if (tick.sealReason != null) {
                sealedAt = nowMedia
                sealReason = tick.sealReason
                break
            }
        }

        assertEquals(SurgeSealReason.BASE_POST_REACHED, sealReason)
        assertEquals(trigger.atMediaMillis + 15_000L, sealedAt)
        assertFalse(session.extended)

        val sealed = checkNotNull(sealSurgeCaptureBuffers(videoBuffer, dmBuffer, detector, session, sealReason!!))
        try {
            assertEquals(20_000L, sealed.snapshot.sliceStartOutTs)
            assertEquals(sealedAt, sealed.snapshot.sliceEndOutTs)
            assertTrue("触发原因应包含前+后时长：${sealed.triggerReason}", sealed.triggerReason.contains("+后15秒"))
            assertFalse("未延展不应带智能延展标签：${sealed.triggerReason}", sealed.triggerReason.contains("智能延展"))
            assertTrue("激增前弹幕不应被主缓冲淘汰丢失", sealed.danmaku.any { it.text == "pre-roll-chat" })
            assertTrue("续录期后置弹幕应完整保留", sealed.danmaku.any { it.text == "hot-15-0" })
        } finally {
            sealed.snapshot.release()
            videoBuffer.close(sealedAt ?: 60_000L)
        }
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `smart extend keeps recording while hot and seals after quiet tail`() {
        val dir = temp.newFolder()
        val videoBuffer = ReplayChunkBuffer(dir, windowMillis = 30_000L, targetChunkMillis = 1_000L)
        val dmBuffer = ReplayDanmakuBuffer(windowMillis = 30_000L, sessionPlatform = PlatformId.BILIBILI)
        val detector = ReplayDanmakuSurgeDetector(
            sessionPlatform = PlatformId.BILIBILI,
            sensitivity = ReplaySurgeSensitivity.BALANCED,
            cooldownSeconds = 60,
            warmupMillis = 20_000L,
            minBufferedMillis = 15_000L,
        )
        videoBuffer.onTag(avcConfig(), 0L, 100_000L)
        feedVideoRange(videoBuffer, 0L, 30_000L)
        val trigger = triggerSurge(detector, dmBuffer, atStartMs = 29_000L, count = 10, stepMs = 100L)

        val videoCap = checkNotNull(videoBuffer.beginPinnedCapture(20_000L))
        val dmCap = dmBuffer.beginPinnedCapture(videoCap.startOutTs)
        val session = SurgePostRollSession(
            videoCapture = videoCap,
            danmakuCapture = dmCap,
            trigger = trigger,
            preRollMillis = 20_000L,
            postMillis = 20_000L,
            smartExtend = true,
            maxPostMillis = 60_000L,
            startedWallMillis = 100_000L + trigger.atMediaMillis,
        )

        // 激增后持续刷屏 28 秒（超过基础 20s，触发智能延展），随后完全安静。
        var sealReason: SurgeSealReason? = null
        var sealedOffsetSec = -1
        for (offsetSec in 1..50) {
            val nowMedia = trigger.atMediaMillis + offsetSec * 1_000L
            videoBuffer.onTag(keyFrame(), nowMedia, 100_000L + nowMedia)
            if (offsetSec <= 28) {
                repeat(4) { j ->
                    val item = chat(nowMedia - 300L + j * 100L, text = "extend-$offsetSec-$j")
                    dmBuffer.append(item)
                    detector.onDanmaku(item, bufferedMillis = 50_000L, savingCount = 1)
                }
            }
            val tick = session.evaluateTick(
                nowMediaMillis = nowMedia,
                nowWallMillis = 100_000L + nowMedia,
                streamActive = true,
                surgeDetector = detector,
            )
            if (offsetSec == 20) {
                assertNull("第 20 秒仍在刷屏，不得提前封口", tick.sealReason)
                assertTrue("超过基础后置仍在延展，应标记 extended=true", tick.extended)
            }
            if (offsetSec == 35) {
                assertNull("安静仅 7 秒（< 8 秒尾窗），尚未封口", tick.sealReason)
            }
            if (tick.sealReason != null) {
                sealReason = tick.sealReason
                sealedOffsetSec = offsetSec
                break
            }
        }

        assertEquals(SurgeSealReason.QUIET_TAIL_REACHED, sealReason)
        assertEquals("最后一条火爆弹幕在第 28 秒，安静满 8 秒后在第 36 秒封口", 36, sealedOffsetSec)
        assertTrue(session.extended)

        val sealed = checkNotNull(sealSurgeCaptureBuffers(videoBuffer, dmBuffer, detector, session, sealReason!!))
        try {
            assertTrue(sealed.extended)
            assertTrue("触发文案应包含智能延展：${sealed.triggerReason}", sealed.triggerReason.contains("·智能延展"))
            assertTrue(sealed.danmaku.any { it.text == "extend-28-3" })
        } finally {
            sealed.snapshot.release()
            videoBuffer.close(trigger.atMediaMillis + 40_000L)
        }
    }

    @Test
    fun `smart extend stops at maxPostSeconds when chat remains hot continuously`() {
        val dir = temp.newFolder()
        val videoBuffer = ReplayChunkBuffer(dir, windowMillis = 30_000L, targetChunkMillis = 1_000L)
        val dmBuffer = ReplayDanmakuBuffer(windowMillis = 30_000L, sessionPlatform = PlatformId.BILIBILI)
        val detector = ReplayDanmakuSurgeDetector(
            sessionPlatform = PlatformId.BILIBILI,
            sensitivity = ReplaySurgeSensitivity.BALANCED,
            cooldownSeconds = 60,
            warmupMillis = 20_000L,
            minBufferedMillis = 15_000L,
        )
        videoBuffer.onTag(avcConfig(), 0L, 100_000L)
        feedVideoRange(videoBuffer, 0L, 30_000L)
        val trigger = triggerSurge(detector, dmBuffer, atStartMs = 29_000L, count = 10, stepMs = 100L)

        val videoCap = checkNotNull(videoBuffer.beginPinnedCapture(15_000L))
        val session = SurgePostRollSession(
            videoCapture = videoCap,
            danmakuCapture = dmBuffer.beginPinnedCapture(videoCap.startOutTs),
            trigger = trigger,
            preRollMillis = 15_000L,
            postMillis = 15_000L,
            smartExtend = true,
            maxPostMillis = 40_000L,
            startedWallMillis = 100_000L + trigger.atMediaMillis,
        )

        var sealReason: SurgeSealReason? = null
        var sealedOffsetSec = -1
        for (offsetSec in 1..45) {
            val nowMedia = trigger.atMediaMillis + offsetSec * 1_000L
            videoBuffer.onTag(keyFrame(), nowMedia, 100_000L + nowMedia)
            repeat(5) { j ->
                val item = chat(nowMedia - 200L + j * 40L, text = "nonstop-$offsetSec-$j")
                dmBuffer.append(item)
                detector.onDanmaku(item, bufferedMillis = 60_000L, savingCount = 1)
            }
            val tick = session.evaluateTick(
                nowMediaMillis = nowMedia,
                nowWallMillis = 100_000L + nowMedia,
                streamActive = true,
                surgeDetector = detector,
            )
            if (tick.sealReason != null) {
                sealReason = tick.sealReason
                sealedOffsetSec = offsetSec
                break
            }
        }

        assertEquals(SurgeSealReason.MAX_POST_REACHED, sealReason)
        assertEquals(40, sealedOffsetSec)
        assertTrue(session.extended)
        val sealed = checkNotNull(sealSurgeCaptureBuffers(videoBuffer, dmBuffer, detector, session, sealReason!!))
        sealed.snapshot.release()
        videoBuffer.close(trigger.atMediaMillis + 45_000L)
    }

    @Test
    fun `repeated peaks during active capture extend without splitting and cooldown anchors at sealed sliceEndOutTs`() {
        val dir = temp.newFolder()
        val videoBuffer = ReplayChunkBuffer(dir, windowMillis = 30_000L, targetChunkMillis = 1_000L)
        val dmBuffer = ReplayDanmakuBuffer(windowMillis = 30_000L, sessionPlatform = PlatformId.BILIBILI)
        val detector = ReplayDanmakuSurgeDetector(
            sessionPlatform = PlatformId.BILIBILI,
            sensitivity = ReplaySurgeSensitivity.BALANCED,
            cooldownSeconds = 30,
            warmupMillis = 20_000L,
            minBufferedMillis = 15_000L,
        )
        videoBuffer.onTag(avcConfig(), 0L, 100_000L)
        feedVideoRange(videoBuffer, 0L, 30_000L)
        val trigger = triggerSurge(detector, dmBuffer, atStartMs = 29_000L, count = 10, stepMs = 100L)

        val videoCap = checkNotNull(videoBuffer.beginPinnedCapture(20_000L))
        val session = SurgePostRollSession(
            videoCapture = videoCap,
            danmakuCapture = dmBuffer.beginPinnedCapture(videoCap.startOutTs),
            trigger = trigger,
            preRollMillis = 20_000L,
            postMillis = 20_000L,
            smartExtend = true,
            maxPostMillis = 60_000L,
            startedWallMillis = 100_000L + trigger.atMediaMillis,
        )

        // 在续录期第 15s、第 35s（已超过 30s 冷却时间！）再次大刷屏：
        // 因为 surgeCapturing 占用 savingCount=1，不会拆出第二段，且弹幕进入历史驱动单段持续延展。
        var sealReason: SurgeSealReason? = null
        var sealedMediaMs = 0L
        for (offsetSec in 1..50) {
            val nowMedia = trigger.atMediaMillis + offsetSec * 1_000L
            videoBuffer.onTag(keyFrame(), nowMedia, 100_000L + nowMedia)
            if (offsetSec in listOf(15, 22, 30, 35)) {
                repeat(12) { j ->
                    val item = chat(nowMedia - 500L + j * 40L, text = "wave-$offsetSec-$j")
                    dmBuffer.append(item)
                    val decision = detector.onDanmaku(item, bufferedMillis = 60_000L, savingCount = 1)
                    assertEquals(IgnoreReason.SAVE_IN_PROGRESS, (decision as Decision.Ignored).reason)
                }
            }
            val tick = session.evaluateTick(
                nowMediaMillis = nowMedia,
                nowWallMillis = 100_000L + nowMedia,
                streamActive = true,
                surgeDetector = detector,
            )
            if (tick.sealReason != null) {
                sealReason = tick.sealReason
                sealedMediaMs = nowMedia
                break
            }
        }

        assertEquals(SurgeSealReason.QUIET_TAIL_REACHED, sealReason)
        assertEquals(trigger.atMediaMillis + 43_000L, sealedMediaMs)
        val sealed = checkNotNull(sealSurgeCaptureBuffers(videoBuffer, dmBuffer, detector, session, sealReason!!))
        try {
            assertEquals(sealedMediaMs, sealed.snapshot.sliceEndOutTs)

            // 封口后 10 秒再次爆屏：虽然距离最初触发点已 53s (>30s)，但距离封口时刻仅 10s (<30s)，必须被冷却拦住！
            val tooSoonDecisions = (0 until 15).map { j ->
                detector.onDanmaku(chat(sealedMediaMs + 10_000L + j * 100L), bufferedMillis = 60_000L, savingCount = 0)
            }
            assertTrue(
                "冷却时间起点必须锚定封口时刻：$tooSoonDecisions",
                tooSoonDecisions.all { it is Decision.Ignored && it.reason == IgnoreReason.COOLDOWN },
            )

            // 封口满 30 秒冷却后（+31s）再次爆屏：应正常触发新一轮保存。
            val afterCooldown = (0 until 15).map { j ->
                detector.onDanmaku(chat(sealedMediaMs + 31_000L + j * 100L), bufferedMillis = 60_000L, savingCount = 0)
            }
            assertEquals(1, afterCooldown.count { it is Decision.Triggered })
        } finally {
            sealed.snapshot.release()
            videoBuffer.close(sealedMediaMs)
        }
    }

    @Test
    fun `stream stall and session end rescue active capture without dropping footage or leaking files`() {
        val dir1 = temp.newFolder()
        val videoBuffer1 = ReplayChunkBuffer(dir1, windowMillis = 20_000L, targetChunkMillis = 1_000L)
        val dmBuffer1 = ReplayDanmakuBuffer(windowMillis = 20_000L)
        val detector1 = ReplayDanmakuSurgeDetector(warmupMillis = 20_000L, minBufferedMillis = 15_000L)
        videoBuffer1.onTag(avcConfig(), 0L, 100_000L)
        feedVideoRange(videoBuffer1, 0L, 30_000L)
        val trigger1 = triggerSurge(detector1, dmBuffer1, atStartMs = 29_000L)
        val videoCap1 = checkNotNull(videoBuffer1.beginPinnedCapture(15_000L))
        val session1 = SurgePostRollSession(
            videoCapture = videoCap1,
            danmakuCapture = dmBuffer1.beginPinnedCapture(videoCap1.startOutTs),
            trigger = trigger1,
            preRollMillis = 15_000L,
            postMillis = 20_000L,
            smartExtend = true,
            maxPostMillis = 60_000L,
            startedWallMillis = 100_000L + trigger1.atMediaMillis,
        )

        // 先正常推进 4 秒，再模拟断流停滞 -> 立刻触发 STREAM_STALLED 抢救封口。
        feedVideoRange(videoBuffer1, 31_000L, 34_000L)
        assertNull(
            session1.evaluateTick(34_000L, 134_000L, streamActive = true, surgeDetector = detector1).sealReason,
        )
        val stallTick = session1.evaluateTick(34_000L, 139_000L, streamActive = false, surgeDetector = detector1)
        assertEquals(SurgeSealReason.STREAM_STALLED, stallTick.sealReason)
        val rescuedStall = checkNotNull(
            sealSurgeCaptureBuffers(videoBuffer1, dmBuffer1, detector1, session1, stallTick.sealReason!!),
        )
        assertEquals(34_000L, rescuedStall.snapshot.sliceEndOutTs)
        rescuedStall.snapshot.release()
        videoBuffer1.close(34_000L)
        assertTrue(dir1.listFiles().orEmpty().isEmpty())

        // 场景二：下播或手动停止监控 -> SESSION_ENDED 抢救封口，随后 close 不得破坏已封口快照文件。
        val dir2 = temp.newFolder()
        val videoBuffer2 = ReplayChunkBuffer(dir2, windowMillis = 20_000L, targetChunkMillis = 1_000L)
        val dmBuffer2 = ReplayDanmakuBuffer(windowMillis = 20_000L)
        val detector2 = ReplayDanmakuSurgeDetector(warmupMillis = 20_000L, minBufferedMillis = 15_000L)
        videoBuffer2.onTag(avcConfig(), 0L, 100_000L)
        feedVideoRange(videoBuffer2, 0L, 30_000L)
        val trigger2 = triggerSurge(detector2, dmBuffer2, atStartMs = 29_000L)
        val videoCap2 = checkNotNull(videoBuffer2.beginPinnedCapture(15_000L))
        val dmCap2 = dmBuffer2.beginPinnedCapture(videoCap2.startOutTs)
        val session2 = SurgePostRollSession(
            videoCapture = videoCap2,
            danmakuCapture = dmCap2,
            trigger = trigger2,
            preRollMillis = 15_000L,
            postMillis = 20_000L,
            smartExtend = true,
            maxPostMillis = 60_000L,
            startedWallMillis = 100_000L + trigger2.atMediaMillis,
        )
        feedVideoRange(videoBuffer2, 31_000L, 36_000L)
        dmBuffer2.append(chat(35_000L, text = "before-offline"))

        val rescuedEnd = checkNotNull(
            sealSurgeCaptureBuffers(videoBuffer2, dmBuffer2, detector2, session2, SurgeSealReason.SESSION_ENDED),
        )
        videoBuffer2.close(36_000L)
        try {
            assertEquals(SurgeSealReason.SESSION_ENDED, rescuedEnd.sealReason)
            assertEquals(36_000L, rescuedEnd.snapshot.sliceEndOutTs)
            assertTrue(rescuedEnd.snapshot.pinnedFiles.all { it.isFile })
            assertTrue(rescuedEnd.danmaku.any { it.text == "before-offline" })
        } finally {
            rescuedEnd.snapshot.release()
        }
        assertTrue(dir2.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `wall clock timeout seals frozen media clock and preSeconds policy resolves boundaries`() {
        val dir = temp.newFolder()
        val videoBuffer = ReplayChunkBuffer(dir, windowMillis = 20_000L, targetChunkMillis = 1_000L)
        val dmBuffer = ReplayDanmakuBuffer(windowMillis = 20_000L)
        val detector = ReplayDanmakuSurgeDetector(warmupMillis = 20_000L, minBufferedMillis = 15_000L)
        videoBuffer.onTag(avcConfig(), 0L, 100_000L)
        feedVideoRange(videoBuffer, 0L, 30_000L)
        val trigger = triggerSurge(detector, dmBuffer, atStartMs = 29_000L)
        val videoCap = checkNotNull(videoBuffer.beginPinnedCapture(15_000L))
        val session = SurgePostRollSession(
            videoCapture = videoCap,
            danmakuCapture = null,
            trigger = trigger,
            preRollMillis = 15_000L,
            postMillis = 20_000L,
            smartExtend = true,
            maxPostMillis = 45_000L,
            startedWallMillis = 200_000L,
        )

        // 媒体时钟停滞不前时，墙钟超过 maxPostMillis + 15_000L 兜底封口。
        assertNull(
            session.evaluateTick(trigger.atMediaMillis, 200_000L + 60_000L, streamActive = true, surgeDetector = detector).sealReason,
        )
        val timeoutTick = session.evaluateTick(
            nowMediaMillis = trigger.atMediaMillis,
            nowWallMillis = 200_000L + 60_001L,
            streamActive = true,
            surgeDetector = detector,
        )
        assertEquals(SurgeSealReason.WALL_CLOCK_TIMEOUT, timeoutTick.sealReason)
        videoBuffer.cancelPinnedCapture(videoCap)
        videoBuffer.close(30_000L)

        // preSeconds = 0 跟随完整回溯时长；大于回溯上限时截断到回溯上限。
        assertEquals(180_000L, SurgePostRollPolicy(preSeconds = 0).resolvePreRollMillis(180_000L))
        assertEquals(60_000L, SurgePostRollPolicy(preSeconds = 120).resolvePreRollMillis(60_000L))
        assertEquals(30_000L, SurgePostRollPolicy(preSeconds = 30).resolvePreRollMillis(300_000L))
    }

    @Test
    fun `ReplayController configure and applyConfigUpdate propagate all custom surge and post-roll policies`() {
        try {
            ReplayController.configure(
                replaySurgeCustomEnabled = { true },
                replaySurgeWindowSeconds = { 9 },
                replaySurgeMinBurstCount = { 12 },
                replaySurgeMinMultiplier = { 3.1 },
                replaySurgeBaselineFloor = { 0.45 },
                replaySurgePreSeconds = { 60 },
                replaySurgePostSeconds = { 30 },
                replaySurgeSmartExtend = { false },
                replaySurgeMaxPostSeconds = { 90 },
            )
            assertTrue(provider<Boolean>("replaySurgeCustomEnabledProvider")())
            assertEquals(9, provider<Int>("replaySurgeWindowSecondsProvider")())
            assertEquals(12, provider<Int>("replaySurgeMinBurstCountProvider")())
            assertEquals(3.1, provider<Double>("replaySurgeMinMultiplierProvider")(), 1e-6)
            assertEquals(0.45, provider<Double>("replaySurgeBaselineFloorProvider")(), 1e-6)
            assertEquals(60, provider<Int>("replaySurgePreSecondsProvider")())
            assertEquals(30, provider<Int>("replaySurgePostSecondsProvider")())
            assertFalse(provider<Boolean>("replaySurgeSmartExtendProvider")())
            assertEquals(90, provider<Int>("replaySurgeMaxPostSecondsProvider")())

            ReplayController.applyConfigUpdate(
                globalDurationSeconds = MonitorConfig.DEFAULT_REPLAY_DURATION_SECONDS,
                maxBufferBytes = MonitorConfig.DEFAULT_REPLAY_MAX_BUFFER_BYTES,
                surgeCustomEnabled = false,
                surgeWindowSeconds = 100, // 超出上限，应清洗为 15
                surgeMinBurstCount = 1, // 低于下限，应清洗为 3
                surgeMinMultiplier = 9.9, // 超出上限，应清洗为 6.0
                surgeBaselineFloor = 0.01, // 低于下限，应清洗为 0.10
                surgePreSeconds = 0, // 跟随回溯时长
                surgePostSeconds = 45,
                surgeSmartExtend = true,
                surgeMaxPostSeconds = 30, // 小于 postSeconds，应提升到 45
            )
            assertFalse(provider<Boolean>("replaySurgeCustomEnabledProvider")())
            assertEquals(15, provider<Int>("replaySurgeWindowSecondsProvider")())
            assertEquals(3, provider<Int>("replaySurgeMinBurstCountProvider")())
            assertEquals(6.0, provider<Double>("replaySurgeMinMultiplierProvider")(), 1e-6)
            assertEquals(0.10, provider<Double>("replaySurgeBaselineFloorProvider")(), 1e-6)
            assertEquals(0, provider<Int>("replaySurgePreSecondsProvider")())
            assertEquals(45, provider<Int>("replaySurgePostSecondsProvider")())
            assertTrue(provider<Boolean>("replaySurgeSmartExtendProvider")())
            assertEquals(45, provider<Int>("replaySurgeMaxPostSecondsProvider")())

            // 验证 ReplaySession 新增字段带默认值且不破坏构造。
            val session = ReplaySession(key = "bilibili:1", platform = PlatformId.BILIBILI, roomInput = "1")
            assertFalse(session.surgeCapturing)
            assertEquals(0, session.surgeCaptureElapsedSeconds)
            assertFalse(session.surgeCaptureExtended)
            assertNotNull(session.copy(surgeCapturing = true, surgeCaptureElapsedSeconds = 14, surgeCaptureExtended = true))
        } finally {
            ReplayController.configure()
        }
    }

    @Test
    fun `immediate stream stall at trigger moment seals after four seconds without waiting for wall timeout`() {
        val dir = temp.newFolder()
        val videoBuffer = ReplayChunkBuffer(dir, windowMillis = 20_000L, targetChunkMillis = 1_000L)
        val dmBuffer = ReplayDanmakuBuffer(windowMillis = 20_000L)
        val detector = ReplayDanmakuSurgeDetector(warmupMillis = 20_000L, minBufferedMillis = 15_000L)
        videoBuffer.onTag(avcConfig(), 0L, 100_000L)
        feedVideoRange(videoBuffer, 0L, 30_000L)
        val trigger = triggerSurge(detector, dmBuffer, atStartMs = 29_000L)
        val videoCap = checkNotNull(videoBuffer.beginPinnedCapture(15_000L))
        val dmCap = dmBuffer.beginPinnedCapture(videoCap.startOutTs)
        val startedWall = 200_000L
        val session = SurgePostRollSession(
            videoCapture = videoCap,
            danmakuCapture = dmCap,
            trigger = trigger,
            preRollMillis = 15_000L,
            postMillis = 20_000L,
            smartExtend = true,
            maxPostMillis = 60_000L,
            startedWallMillis = startedWall,
        )

        // 触发瞬间即断流（媒体时间完全未推进 hasAdvanced == false）：未满 4 秒暂不封口，满 4 秒立刻抢救封口。
        val beforeThreshold = session.evaluateTick(
            nowMediaMillis = trigger.atMediaMillis,
            nowWallMillis = startedWall + STREAM_STALL_THRESHOLD_MILLIS - 1L,
            streamActive = false,
            surgeDetector = detector,
        )
        assertNull("停滞未满 4 秒不应提前封口", beforeThreshold.sealReason)

        val atThreshold = session.evaluateTick(
            nowMediaMillis = trigger.atMediaMillis,
            nowWallMillis = startedWall + STREAM_STALL_THRESHOLD_MILLIS,
            streamActive = false,
            surgeDetector = detector,
        )
        assertEquals(SurgeSealReason.STREAM_STALLED, atThreshold.sealReason)

        val rescued = checkNotNull(
            sealSurgeCaptureBuffers(videoBuffer, dmBuffer, detector, session, atThreshold.sealReason!!),
        )
        try {
            assertEquals(30_000L, rescued.snapshot.sliceEndOutTs)
            assertTrue(rescued.snapshot.pinnedFiles.all { it.isFile })
        } finally {
            rescued.snapshot.release()
            videoBuffer.close(30_000L)
        }
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `disabling auto save during active post-roll cancels job clears state and releases all pins`() {
        val dir = temp.newFolder()
        val videoBuffer = ReplayChunkBuffer(dir, windowMillis = 3_000L, targetChunkMillis = 1_000L)
        val dmBuffer = ReplayDanmakuBuffer(windowMillis = 3_000L, sessionPlatform = PlatformId.BILIBILI)
        val detector = ReplayDanmakuSurgeDetector(
            sessionPlatform = PlatformId.BILIBILI,
            sensitivity = ReplaySurgeSensitivity.BALANCED,
            cooldownSeconds = 60,
            warmupMillis = 0L,
            minBufferedMillis = 0L,
        )
        videoBuffer.onTag(avcConfig(), 0L, 100_000L)
        feedVideoRange(videoBuffer, 0L, 5_000L)
        dmBuffer.append(chat(2_500L, text = "pre-chat"))
        val trigger = triggerSurge(detector, dmBuffer, atStartMs = 4_000L, bufferedMillis = 5_000L)

        val videoCap = checkNotNull(videoBuffer.beginPinnedCapture(preRollMillis = 3_000L))
        val dmCap = dmBuffer.beginPinnedCapture(videoCap.startOutTs)
        // 收紧字节上限并继续写入，让旧分片从主环淘汰、仅靠 videoCap 的 Pin 停留在磁盘。
        videoBuffer.updateLimits(windowMillis = 2_000L, maxBufferBytes = 1L)
        feedVideoRange(videoBuffer, 6_000L, 12_000L)
        assertTrue("释放 Pin 前应有多块已淘汰分片受 Pin 保护滞留磁盘", dir.listFiles().orEmpty().size > 1)

        val monitorJob = Job()
        val session = SurgePostRollSession(
            videoCapture = videoCap,
            danmakuCapture = dmCap,
            trigger = trigger,
            preRollMillis = 3_000L,
            postMillis = 20_000L,
            smartExtend = true,
            maxPostMillis = 60_000L,
            startedWallMillis = 100_000L,
        ).apply {
            job = monitorJob
        }

        val key = "bilibili:test-cancel-post-roll"
        try {
            ReplayController.installActiveSurgeCaptureForTest(
                key = key,
                bufferDir = dir,
                buffer = videoBuffer,
                danmakuBuffer = dmBuffer,
                surgeDetector = detector,
                capture = session,
            )
            assertTrue(ReplayController.session(key)?.surgeCapturing == true)

            // 保持自动保存开启时热更新其他参数，不得中断在途续录。
            ReplayController.applyConfigUpdate(
                globalDurationSeconds = 60,
                maxBufferBytes = 1L,
                autoSaveOnDanmakuSurge = true,
            )
            assertTrue(ReplayController.session(key)?.surgeCapturing == true)
            assertTrue(monitorJob.isActive)
            assertFalse(session.sealedOnce.get())
            assertFalse(videoCap.isSealed)

            // 关闭「弹幕激增自动保存」后，必须立即中止在途续录、取消监测协程并释放全部 Pin。
            ReplayController.applyConfigUpdate(
                globalDurationSeconds = 60,
                maxBufferBytes = 1L,
                autoSaveOnDanmakuSurge = false,
            )
            assertTrue(session.sealedOnce.get())
            assertTrue(videoCap.isSealed)
            assertTrue(monitorJob.isCancelled)
            val updated = checkNotNull(ReplayController.session(key))
            assertFalse(updated.surgeCapturing)
            assertEquals(0, updated.surgeCaptureElapsedSeconds)
            assertFalse(updated.surgeCaptureExtended)
            assertNull("视频 Pin 应已取消", videoBuffer.finishPinnedCapture(videoCap))
            assertTrue("弹幕 Pin 应已取消", dmBuffer.finishPinnedCapture(dmCap, 0L, 20_000L).isEmpty())
            assertEquals("释放 Pin 后仅保留主环最新 1 个磁盘块", 1, dir.listFiles().orEmpty().size)
        } finally {
            ReplayController.removeTestHandle(key)
            ReplayController.configure()
            videoBuffer.close(12_000L)
        }
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> provider(fieldName: String): () -> T =
        ReplayController.javaClass.getDeclaredField(fieldName).apply { isAccessible = true }
            .get(ReplayController) as () -> T
}
