package com.liverec.desktop.replay

import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.GiftMeta
import com.liverec.desktop.data.MarkerSource
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.PerRoomSurgePolicy
import com.liverec.desktop.data.ReplayHotkeyAction
import com.liverec.desktop.data.ReplaySurgeParams
import com.liverec.desktop.data.ReplaySurgeSensitivity
import com.liverec.desktop.data.SWITCH_OFF
import com.liverec.desktop.data.SWITCH_ON
import com.liverec.desktop.data.SessionMarkerStore
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.recorder.Flv
import com.liverec.desktop.recorder.FlvReader
import com.liverec.desktop.recorder.FlvTag
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.replay.ReplayDanmakuSurgeDetector.Decision
import com.liverec.desktop.replay.ReplayDanmakuSurgeDetector.IgnoreReason
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.buffer
import okio.source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.TimeZone
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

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
                replaySurgePreSeconds = { 60 },
                replaySurgePostSeconds = { 30 },
                replaySurgeSmartExtend = { false },
                replaySurgeMaxPostSeconds = { 90 },
            )
            assertTrue(provider<Boolean>("replaySurgeCustomEnabledProvider")())
            assertEquals(9, provider<Int>("replaySurgeWindowSecondsProvider")())
            assertEquals(12, provider<Int>("replaySurgeMinBurstCountProvider")())
            assertEquals(3.1, provider<Double>("replaySurgeMinMultiplierProvider")(), 1e-6)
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
                surgePreSeconds = 0, // 跟随回溯时长
                surgePostSeconds = 45,
                surgeSmartExtend = true,
                surgeMaxPostSeconds = 30, // 小于 postSeconds，应提升到 45
            )
            assertFalse(provider<Boolean>("replaySurgeCustomEnabledProvider")())
            assertEquals(15, provider<Int>("replaySurgeWindowSecondsProvider")())
            assertEquals(3, provider<Int>("replaySurgeMinBurstCountProvider")())
            assertEquals(6.0, provider<Double>("replaySurgeMinMultiplierProvider")(), 1e-6)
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

    @Test
    fun `adjustable quietTailMillis controls smart extend seal timing and tracks post-roll peaks`() {
        for ((quietTailMs, expectedSealedSec) in listOf(6_000L to 34, 12_000L to 40)) {
            val dir = temp.newFolder()
            val videoBuffer = ReplayChunkBuffer(dir, windowMillis = 30_000L, targetChunkMillis = 1_000L)
            val dmBuffer = ReplayDanmakuBuffer(windowMillis = 30_000L, sessionPlatform = PlatformId.BILIBILI)
            val detector = ReplayDanmakuSurgeDetector(
                sessionPlatform = PlatformId.BILIBILI,
                sensitivity = ReplaySurgeSensitivity.BALANCED,
                cooldownSeconds = 60,
                warmupMillis = 20_000L,
                minBufferedMillis = 15_000L,
                smartScoringEnabled = true,
            )
            videoBuffer.onTag(avcConfig(), 0L, 100_000L)
            feedVideoRange(videoBuffer, 0L, 30_000L)
            val trigger = triggerSurge(detector, dmBuffer, atStartMs = 29_000L, count = 10, stepMs = 100L)

            val policy = SurgePostRollPolicy(
                preSeconds = 20,
                postSeconds = 20,
                smartExtend = true,
                maxPostSeconds = 60,
                quietTailMillis = quietTailMs,
            )
            val videoCap = checkNotNull(videoBuffer.beginPinnedCapture(policy.resolvePreRollMillis(120_000L)))
            val dmCap = dmBuffer.beginPinnedCapture(videoCap.startOutTs)
            val session = SurgePostRollSession(
                videoCapture = videoCap,
                danmakuCapture = dmCap,
                trigger = trigger,
                preRollMillis = policy.resolvePreRollMillis(120_000L),
                postMillis = policy.postMillis,
                smartExtend = policy.smartExtend,
                maxPostMillis = policy.maxPostMillis,
                startedWallMillis = 100_000L + trigger.atMediaMillis,
                quietTailMillis = policy.quietTailMillis,
            )

            var sealReason: SurgeSealReason? = null
            var sealedOffsetSec = -1
            for (offsetSec in 1..50) {
                val nowMedia = trigger.atMediaMillis + offsetSec * 1_000L
                videoBuffer.onTag(keyFrame(), nowMedia, 100_000L + nowMedia)
                if (offsetSec <= 28) {
                    // 第 15 秒给一波更高能的弹幕，验证续录期峰值倍率与峰值条数追踪。
                    val batch = if (offsetSec == 15) 18 else 4
                    val step = if (offsetSec == 15) 20L else 100L
                    repeat(batch) { j ->
                        val item = chat(
                            atMillis = nowMedia - (batch - 1 - j) * step,
                            text = if (offsetSec == 15) "666卧槽-$j" else "extend-$offsetSec-$j",
                            uid = (100 + j).toLong(),
                        )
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
                if (offsetSec == expectedSealedSec - 1) {
                    assertNull("quietTail=${quietTailMs}ms 在第 ${offsetSec}s 不应提前封口", tick.sealReason)
                }
                if (tick.sealReason != null) {
                    sealReason = tick.sealReason
                    sealedOffsetSec = offsetSec
                    break
                }
            }

            assertEquals(SurgeSealReason.QUIET_TAIL_REACHED, sealReason)
            assertEquals("quietTail=${quietTailMs}ms 应在第 ${expectedSealedSec}s 准时封口", expectedSealedSec, sealedOffsetSec)
            val sealed = checkNotNull(sealSurgeCaptureBuffers(videoBuffer, dmBuffer, detector, session, sealReason!!))
            try {
                assertTrue("续录期更大波峰应刷新 peakBurstCount：${sealed.peakBurstCount}", sealed.peakBurstCount >= 18)
                assertTrue("续录期更大波峰应刷新 peakRatio：${sealed.peakRatio} vs ${trigger.ratio}", sealed.peakRatio > trigger.ratio)
                assertTrue(
                    "续录期更大波峰应刷新 highlightScore：${sealed.highlightScore} vs ${trigger.highlightScore}",
                    sealed.highlightScore > trigger.highlightScore,
                )
                assertEquals(trigger.atMediaMillis, sealed.triggerMediaMillis)
            } finally {
                sealed.snapshot.release()
                videoBuffer.close(trigger.atMediaMillis + 50_000L)
            }
            assertTrue(dir.listFiles().orEmpty().isEmpty())
        }
    }

    @Test
    fun `bitrate monitor lag compensation expands preRollMillis within target window`() {
        val monitor = ReplayBitrateMonitor()
        fun videoTag(bytes: Int) = FlvTag(
            Flv.TAG_VIDEO,
            0,
            ByteArray(bytes).apply {
                this[0] = 0x17
                this[1] = 1
            },
        )

        // 0..23s 稳定 100 KB/s 基线，24..28s 动作起手飙升至 220 KB/s（早于 30s 弹幕激增 6 秒）。
        for (sec in 0..23) {
            monitor.onTag(videoTag(100 * 1024), sec * 1_000L)
        }
        for (sec in 24..28) {
            monitor.onTag(videoTag(220 * 1024), sec * 1_000L)
        }
        for (sec in 29..30) {
            monitor.onTag(videoTag(150 * 1024), sec * 1_000L)
        }

        val policy = SurgePostRollPolicy(preSeconds = 30, postSeconds = 20)
        val (compensatedPre, appliedExtra) = resolveEffectiveSurgePreRollMillis(
            policy = policy,
            targetWindowMillis = 120_000L,
            triggerMediaMillis = 30_000L,
            bitrateMonitor = monitor,
            bitrateLagCompensationEnabled = true,
        )
        assertEquals(6_000L, appliedExtra)
        assertEquals(36_000L, compensatedPre)

        // 关闭滞后补偿时严格维持基础 preRoll。
        val (uncompensatedPre, zeroExtra) = resolveEffectiveSurgePreRollMillis(
            policy = policy,
            targetWindowMillis = 120_000L,
            triggerMediaMillis = 30_000L,
            bitrateMonitor = monitor,
            bitrateLagCompensationEnabled = false,
        )
        assertEquals(0L, zeroExtra)
        assertEquals(30_000L, uncompensatedPre)

        // 扩增后的 preRoll 不得超过目标回溯总窗。
        val (clampedPre, clampedExtra) = resolveEffectiveSurgePreRollMillis(
            policy = policy,
            targetWindowMillis = 33_000L,
            triggerMediaMillis = 30_000L,
            bitrateMonitor = monitor,
            bitrateLagCompensationEnabled = true,
        )
        assertEquals(33_000L, clampedPre)
        assertEquals(3_000L, clampedExtra)

        // 自定义滞后补偿上限（如 4s）正确收紧本次前置补偿。
        val (customCapPre, customCapExtra) = resolveEffectiveSurgePreRollMillis(
            policy = policy,
            targetWindowMillis = 120_000L,
            triggerMediaMillis = 30_000L,
            bitrateMonitor = monitor,
            bitrateLagCompensationEnabled = true,
            maxLagCompensationMillis = 4_000L,
        )
        assertEquals(4_000L, customCapExtra)
        assertEquals(34_000L, customCapPre)

        // 放宽上限到 18s 可捕捉 15s 前的画面动作起手。
        val longMonitor = ReplayBitrateMonitor()
        for (sec in 0..84) {
            longMonitor.onTag(videoTag(100 * 1024), sec * 1_000L)
        }
        for (sec in 85..89) {
            longMonitor.onTag(videoTag(240 * 1024), sec * 1_000L)
        }
        for (sec in 90..100) {
            longMonitor.onTag(videoTag(100 * 1024), sec * 1_000L)
        }
        val (widePre, wideExtra) = resolveEffectiveSurgePreRollMillis(
            policy = policy,
            targetWindowMillis = 120_000L,
            triggerMediaMillis = 100_000L,
            bitrateMonitor = longMonitor,
            bitrateLagCompensationEnabled = true,
            maxLagCompensationMillis = 18_000L,
        )
        assertEquals(15_000L, wideExtra)
        assertEquals(45_000L, widePre)

        // 流重置后清空历史码率基线，不再误补偿。
        monitor.onStreamReset()
        val (afterResetPre, afterResetExtra) = resolveEffectiveSurgePreRollMillis(
            policy = policy,
            targetWindowMillis = 120_000L,
            triggerMediaMillis = 30_000L,
            bitrateMonitor = monitor,
            bitrateLagCompensationEnabled = true,
        )
        assertEquals(0L, afterResetExtra)
        assertEquals(30_000L, afterResetPre)
    }

    @Test
    fun `global hotkey debounces repeated triggers within 2_5s without emitting failure toast`() = runBlocking {
        val dir = temp.newFolder()
        val videoBuffer = ReplayChunkBuffer(dir, windowMillis = 60_000L, targetChunkMillis = 1_000L)
        videoBuffer.onTag(avcConfig(), 0L, 100_000L)
        feedVideoRange(videoBuffer, 0L, 30_000L)

        val key = "bilibili:test-hotkey-debounce"
        val otherKey = "bilibili:test-hotkey-other-room"
        val otherDir = temp.newFolder()
        val otherBuffer = ReplayChunkBuffer(otherDir, windowMillis = 60_000L, targetChunkMillis = 1_000L)
        otherBuffer.onTag(avcConfig(), 0L, 100_000L)
        feedVideoRange(otherBuffer, 0L, 30_000L)
        val failures = CopyOnWriteArrayList<ReplaySaveEvent.Failed>()
        val collectorJob = launch(start = CoroutineStart.UNDISPATCHED) {
            ReplayController.saveEvents.collect { event ->
                if (event is ReplaySaveEvent.Failed) failures += event
            }
        }
        var fakeClock = 100_000L
        try {
            ReplayController.resetHotkeyDebounceForTest { fakeClock }

            // 无目标时重试，只提示一次失败。
            assertFalse(ReplayController.saveActiveTargetReplay(viaHotkey = true))
            fakeClock += 100L
            assertFalse(ReplayController.saveActiveTargetReplay(viaHotkey = true))

            // 距首次失败 1 秒，房间就绪后应立即放行。
            ReplayController.installBufferingHandleForTest(
                key = key,
                bufferDir = dir,
                buffer = videoBuffer,
                targetWindowSeconds = 60,
                latestOutTs = 30_000L,
            )
            ReplayController.configure(
                replayHotkeyAction = { ReplayHotkeyAction.FORWARD_CAPTURE },
                replaySurgePreSeconds = { 15 },
                replaySurgePostSeconds = { 20 },
            )
            fakeClock += 900L
            assertTrue(ReplayController.saveActiveTargetReplay(viaHotkey = true))
            assertTrue(ReplayController.session(key)?.manualCapturing == true)
            assertEquals(20, ReplayController.session(key)?.manualCaptureTargetSeconds)

            ReplayController.installBufferingHandleForTest(
                key = otherKey,
                bufferDir = otherDir,
                buffer = otherBuffer,
                latestOutTs = 30_000L,
            )
            ReplayController.setPinnedTarget(otherKey)
            fakeClock += 1_000L
            assertFalse(ReplayController.saveActiveTargetReplay(viaHotkey = true))

            // 成功防抖到期后，仍在抓拍的目标不会占用下一次热键。
            fakeClock += 1_500L
            ReplayController.setPinnedTarget(key)
            assertFalse(ReplayController.saveActiveTargetReplay(viaHotkey = true))
            ReplayController.setPinnedTarget(otherKey)
            assertTrue(ReplayController.saveActiveTargetReplay(viaHotkey = true))
            assertTrue(ReplayController.session(otherKey)?.manualCapturing == true)
            delay(50L)
            assertEquals("防抖拦截不得产生额外失败提示", 1, failures.size)
        } finally {
            collectorJob.cancel()
            ReplayController.removeTestHandle(key)
            ReplayController.removeTestHandle(otherKey)
            ReplayController.setPinnedTarget(null)
            ReplayController.resetHotkeyDebounceForTest()
            ReplayController.configure()
            videoBuffer.close(30_000L)
            otherBuffer.close(30_000L)
        }
        assertTrue(dir.listFiles().orEmpty().isEmpty())
        assertTrue(otherDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `manual consecutive save computes incremental overlap window instead of full 300s`() {
        // 纯算术边界覆盖：上次结束 40s 后再存，截取 [lastEnd - 5s, newestEnd] = 45s。
        val plan40s = resolveManualSaveWindowPlan(
            targetWindowMillis = 300_000L,
            lastManualSaveEndOutTs = 300_000L,
            newestEndOutTs = 340_000L,
            incrementalEnabled = true,
        )
        assertTrue(plan40s.incremental)
        assertEquals(45_000L, plan40s.windowMillis)

        // 关闭增量接续时保持完整 300s 窗口。
        val planDisabled = resolveManualSaveWindowPlan(
            targetWindowMillis = 300_000L,
            lastManualSaveEndOutTs = 300_000L,
            newestEndOutTs = 340_000L,
            incrementalEnabled = false,
        )
        assertFalse(planDisabled.incremental)
        assertEquals(300_000L, planDisabled.windowMillis)

        // 间隔过短（2s）钳制到最小 10s；间隔超过目标窗口（320s）退回完整 300s。
        val planTooShort = resolveManualSaveWindowPlan(300_000L, 300_000L, 302_000L, true)
        assertTrue(planTooShort.incremental)
        assertEquals(10_000L, planTooShort.windowMillis)
        val planSameEnd = resolveManualSaveWindowPlan(300_000L, 300_000L, 300_000L, true)
        assertTrue(planSameEnd.incremental)
        assertEquals(10_000L, planSameEnd.windowMillis)
        val planExpired = resolveManualSaveWindowPlan(300_000L, 300_000L, 620_000L, true)
        assertFalse(planExpired.incremental)
        assertEquals(300_000L, planExpired.windowMillis)

        // 自定义重叠秒数：0s 完全不重叠（保留 10s 最小窗口保护）；15s 重叠截取 55s；30s 不超过目标窗口。
        val planZeroOverlap = resolveManualSaveWindowPlan(
            targetWindowMillis = 300_000L,
            lastManualSaveEndOutTs = 300_000L,
            newestEndOutTs = 340_000L,
            incrementalEnabled = true,
            overlapMillis = 0L,
        )
        assertTrue(planZeroOverlap.incremental)
        assertEquals(40_000L, planZeroOverlap.windowMillis)
        val planZeroOverlapTiny = resolveManualSaveWindowPlan(
            targetWindowMillis = 300_000L,
            lastManualSaveEndOutTs = 300_000L,
            newestEndOutTs = 302_000L,
            incrementalEnabled = true,
            overlapMillis = 0L,
        )
        assertTrue(planZeroOverlapTiny.incremental)
        assertEquals(10_000L, planZeroOverlapTiny.windowMillis)
        val planWideOverlap = resolveManualSaveWindowPlan(
            targetWindowMillis = 300_000L,
            lastManualSaveEndOutTs = 300_000L,
            newestEndOutTs = 340_000L,
            incrementalEnabled = true,
            overlapMillis = 15_000L,
        )
        assertTrue(planWideOverlap.incremental)
        assertEquals(55_000L, planWideOverlap.windowMillis)
        val planCappedOverlap = resolveManualSaveWindowPlan(
            targetWindowMillis = 300_000L,
            lastManualSaveEndOutTs = 300_000L,
            newestEndOutTs = 585_000L,
            incrementalEnabled = true,
            overlapMillis = 30_000L,
        )
        assertTrue(planCappedOverlap.incremental)
        assertEquals(300_000L, planCappedOverlap.windowMillis)

        // 结合 ReplayChunkBuffer 验证实际截取边界为 295s..340s（约 45s 而非完整 300s）。
        val dir = temp.newFolder()
        val videoBuffer = ReplayChunkBuffer(dir, windowMillis = 300_000L, targetChunkMillis = 1_000L)
        videoBuffer.onTag(avcConfig(), 0L, 1_000_000L)
        feedVideoRange(videoBuffer, 0L, 300_000L)
        val firstSnap = checkNotNull(videoBuffer.captureSnapshot(300_000L))
        try {
            assertEquals(0L, firstSnap.sliceStartOutTs)
            assertEquals(300_000L, firstSnap.sliceEndOutTs)
            val lastEnd = firstSnap.sliceEndOutTs
            feedVideoRange(videoBuffer, 301_000L, 340_000L)
            val nextPlan = resolveManualSaveWindowPlan(
                targetWindowMillis = 300_000L,
                lastManualSaveEndOutTs = lastEnd,
                newestEndOutTs = 340_000L,
                incrementalEnabled = true,
            )
            assertTrue(nextPlan.incremental)
            assertEquals(45_000L, nextPlan.windowMillis)
            val secondSnap = checkNotNull(videoBuffer.captureSnapshot(nextPlan.windowMillis))
            try {
                assertEquals(295_000L, secondSnap.sliceStartOutTs)
                assertEquals(340_000L, secondSnap.sliceEndOutTs)
                assertEquals(45_000L, secondSnap.durationMillis)
            } finally {
                secondSnap.release()
            }
        } finally {
            firstSnap.release()
            videoBuffer.close(340_000L)
        }
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `manual save cursor advances only on successful exports and never moves backwards`() = runBlocking {
        val ffmpeg = availableFfmpeg()
        val source = syntheticFlv(ffmpeg)
        val dir = temp.newFolder()
        val buffer = ReplayChunkBuffer(dir, windowMillis = 300_000L, targetChunkMillis = 10_000L)
        fun appendClip(offset: Long): Long = source.source().buffer().use { input ->
            val reader = FlvReader(input)
            reader.readFileHeader()
            var end = offset
            while (true) {
                val tag = reader.readTag() ?: break
                if (tag.isScript) continue
                val ts = offset + tag.timestamp
                buffer.onTag(tag, ts, 100_000L + ts)
                end = ts
            }
            end
        }
        val key = "bilibili:test-manual-save-cursor"
        val recordingsRoot = RecordingStorage.root()
        val startOlderExport = CountDownLatch(1)
        val finishOlderExport = CountDownLatch(1)
        val attempts = AtomicInteger()
        val firstEnd = appendClip(0L)
        val firstSnapshot = checkNotNull(buffer.captureSnapshot(300_000L))
        val olderSliceEnd = firstSnapshot.sliceEndOutTs
        firstSnapshot.release()
        try {
            RecordingStorage.setRootDirectory(temp.newFolder("recordings"))
            ReplayController.configure(
                ffmpegPath = {
                    when (attempts.incrementAndGet()) {
                        1 -> File(temp.root, "missing-ffmpeg").absolutePath
                        2 -> {
                            startOlderExport.countDown()
                            check(finishOlderExport.await(30L, TimeUnit.SECONDS))
                            ffmpeg
                        }
                        else -> ffmpeg
                    }
                },
                replayManualIncrementalSave = { true },
            )
            ReplayController.installBufferingHandleForTest(
                key = key,
                bufferDir = dir,
                buffer = buffer,
                targetWindowSeconds = 300,
                latestOutTs = firstEnd,
            )
            assertTrue(ReplayController.saveReplay(key))
            withTimeout(10_000L) {
                while (ReplayController.activeExportCount > 0) delay(20L)
            }
            assertNotNull(ReplayController.session(key)?.message)
            assertNull(ReplayController.lastManualSaveEndOutTsForTest(key))

            assertTrue(ReplayController.saveReplay(key))
            assertTrue(startOlderExport.await(10L, TimeUnit.SECONDS))
            assertNull(ReplayController.lastManualSaveEndOutTsForTest(key))

            val latestEnd = appendClip(2_000L)
            ReplayController.setTestHandleLatestOutTs(key, latestEnd)
            val latestSnapshot = checkNotNull(buffer.captureSnapshot(300_000L))
            val latestSliceEnd = latestSnapshot.sliceEndOutTs
            latestSnapshot.release()
            assertTrue(latestSliceEnd > olderSliceEnd)

            assertTrue(ReplayController.saveReplay(key))
            withTimeout(10_000L) {
                while (ReplayController.session(key)?.isSaving == true &&
                    ReplayController.session(key)?.lastSavedFile == null
                ) delay(20L)
            }
            val newerFile = checkNotNull(ReplayController.session(key)?.lastSavedFile)
            assertEquals(latestSliceEnd, ReplayController.lastManualSaveEndOutTsForTest(key))

            finishOlderExport.countDown()
            withTimeout(10_000L) {
                while (ReplayController.activeExportCount > 0) delay(20L)
            }
            assertTrue("较早发起的导出应最后成功发布", ReplayController.session(key)?.lastSavedFile != newerFile)
            assertEquals(latestSliceEnd, ReplayController.lastManualSaveEndOutTsForTest(key))
        } finally {
            finishOlderExport.countDown()
            try {
                withTimeout(10_000L) {
                    while (ReplayController.activeExportCount > 0) delay(20L)
                }
            } finally {
                ReplayController.removeTestHandle(key)
                ReplayController.configure()
                RecordingStorage.setRootDirectory(recordingsRoot)
                buffer.close(0L)
            }
        }
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `stopped handle keeps buffers until an active manual capture seals without footage`() = runBlocking {
        val key = "bilibili:test-manual-empty-seal"
        val dir = temp.newFolder()
        val video = ReplayChunkBuffer(dir, windowMillis = 30_000L, targetChunkMillis = 1_000L)
        val danmaku = ReplayDanmakuBuffer(windowMillis = 30_000L)
        video.onTag(avcConfig(), 0L, 100_000L)
        feedVideoRange(video, 0L, 10_000L)
        danmaku.append(chat(9_000L))
        ReplayController.installBufferingHandleForTest(key, dir, video, danmaku, latestOutTs = 10_000L)
        try {
            assertTrue(ReplayController.startManualForwardCapture(key))
            val capture = checkNotNull(ReplayController.activeManualCaptureForTest(key))
            capture.job?.let {
                it.cancel()
                it.join()
            }
            val controller = ReplayController.javaClass
            val lock = controller.getDeclaredField("lock").apply { isAccessible = true }.get(ReplayController)
            val handle = synchronized(lock) {
                val handles = controller.getDeclaredField("handles").apply { isAccessible = true }
                    .get(ReplayController) as Map<*, *>
                checkNotNull(handles[key])
            }
            val takeCleanup = controller.getDeclaredMethod("takeCleanupLocked", handle.javaClass)
                .apply { isAccessible = true }
            val seal = controller.getDeclaredMethod(
                "sealAndExportManualCapture", handle.javaClass, ActiveManualCapture::class.java,
                ManualForwardSealReason::class.java,
            ).apply { isAccessible = true }

            val cleanup = synchronized(lock) {
                handle.javaClass.getDeclaredField("stopped").apply { isAccessible = true }.setBoolean(handle, true)
                video.close(10_000L)
                handle.javaClass.getDeclaredField("bufferClosed").apply { isAccessible = true }.setBoolean(handle, true)
                takeCleanup.invoke(ReplayController, handle)
            }
            assertNull(cleanup)
            assertTrue(dir.isDirectory)
            assertTrue(dir in ReplayController.activeBufferDirs())
            assertFalse(danmaku.snapshotSlice(0L, 10_000L).isEmpty())

            // 模拟视频锁定已经失效，控制器仍需释放弹幕并完成目录回收。
            video.cancelPinnedCapture(capture.videoCapture)
            assertEquals(false, seal.invoke(ReplayController, handle, capture, ManualForwardSealReason.SESSION_ENDED))
            assertFalse(dir.exists())
            assertFalse(dir in ReplayController.activeBufferDirs())
            assertTrue(danmaku.snapshotSlice(0L, 10_000L).isEmpty())
        } finally {
            ReplayController.removeTestHandle(key)
            video.close(10_000L)
        }
    }

    @Test
    fun `manual forward capture seals cleanly on target post, rescues on session end, and coexists with surge capture`() {
        // 手动前瞻前留与后录已彻底独立：0 秒前留跟随回溯窗口，后录允许 5..300s 且不再有 0->20s 或 10s 硬锁。
        assertEquals(180_000L, resolveManualForwardPreMillis(0, 180_000L))
        assertEquals(12_000L, resolveManualForwardPreMillis(12, 180_000L))
        assertEquals(60_000L, resolveManualForwardPreMillis(120, 60_000L))
        assertEquals(5_000L, resolveManualForwardPreMillis(-1, 60_000L))

        assertEquals(5_000L, resolveManualForwardPostMillis(0))
        assertEquals(5_000L, resolveManualForwardPostMillis(5))
        assertEquals(30_000L, resolveManualForwardPostMillis(30))
        assertEquals(300_000L, resolveManualForwardPostMillis(300))
        assertEquals(300_000L, resolveManualForwardPostMillis(999))

        // 场景一：正常到达 postMillis 封口，验证前+后视频与弹幕保留及冷却锚定。
        val dir1 = temp.newFolder()
        val videoBuffer1 = ReplayChunkBuffer(dir1, windowMillis = 15_000L, targetChunkMillis = 1_000L)
        val dmBuffer1 = ReplayDanmakuBuffer(windowMillis = 15_000L, sessionPlatform = PlatformId.BILIBILI)
        val detector1 = ReplayDanmakuSurgeDetector(
            sessionPlatform = PlatformId.BILIBILI,
            sensitivity = ReplaySurgeSensitivity.BALANCED,
            cooldownSeconds = 30,
            warmupMillis = 0L,
            minBufferedMillis = 0L,
        )
        videoBuffer1.onTag(avcConfig(), 0L, 100_000L)
        feedVideoRange(videoBuffer1, 0L, 30_000L)
        dmBuffer1.append(chat(20_000L, text = "manual-pre-chat"))

        val videoCap1 = checkNotNull(videoBuffer1.beginPinnedCapture(15_000L))
        val dmCap1 = dmBuffer1.beginPinnedCapture(videoCap1.startOutTs)
        val manual1 = ActiveManualCapture(
            videoCapture = videoCap1,
            danmakuCapture = dmCap1,
            startMediaMillis = 30_000L,
            preRollMillis = 15_000L,
            postMillis = 20_000L,
            startedWallMillis = 130_000L,
            viaHotkey = true,
        )
        feedVideoRange(videoBuffer1, 31_000L, 50_000L)
        dmBuffer1.append(chat(49_000L, text = "manual-post-chat"))

        val beforeTarget = manual1.evaluateTick(nowMediaMillis = 49_000L, nowWallMillis = 149_000L, streamActive = true)
        assertNull(beforeTarget.sealReason)
        assertEquals(19, beforeTarget.elapsedPostSeconds)
        assertEquals(20, beforeTarget.targetPostSeconds)

        val atTarget = manual1.evaluateTick(nowMediaMillis = 50_000L, nowWallMillis = 150_000L, streamActive = true)
        assertEquals(ManualForwardSealReason.TARGET_POST_REACHED, atTarget.sealReason)
        assertEquals(20, atTarget.elapsedPostSeconds)

        val sealed1 = checkNotNull(
            sealManualCaptureBuffers(videoBuffer1, dmBuffer1, detector1, manual1, atTarget.sealReason!!),
        )
        try {
            assertEquals(15_000L, sealed1.snapshot.sliceStartOutTs)
            assertEquals(50_000L, sealed1.snapshot.sliceEndOutTs)
            assertEquals("前瞻抓拍 · 前15秒+后20秒", sealed1.triggerReason)
            assertTrue(sealed1.danmaku.any { it.text == "manual-pre-chat" })
            assertTrue(sealed1.danmaku.any { it.text == "manual-post-chat" })
            val cooled = detector1.onDanmaku(chat(60_000L, text = "after-manual"), bufferedMillis = 50_000L)
            assertEquals(IgnoreReason.COOLDOWN, (cooled as Decision.Ignored).reason)
        } finally {
            sealed1.snapshot.release()
            videoBuffer1.close(50_000L)
        }
        assertTrue(dir1.listFiles().orEmpty().isEmpty())

        // 场景二：下播抢救封口（SESSION_ENDED），随后 close 不破坏快照文件；并验证停滞与墙钟兜底。
        val dir2 = temp.newFolder()
        val videoBuffer2 = ReplayChunkBuffer(dir2, windowMillis = 20_000L, targetChunkMillis = 1_000L)
        val dmBuffer2 = ReplayDanmakuBuffer(windowMillis = 20_000L)
        videoBuffer2.onTag(avcConfig(), 0L, 100_000L)
        feedVideoRange(videoBuffer2, 0L, 30_000L)
        val videoCap2 = checkNotNull(videoBuffer2.beginPinnedCapture(15_000L))
        val dmCap2 = dmBuffer2.beginPinnedCapture(videoCap2.startOutTs)
        val manual2 = ActiveManualCapture(
            videoCapture = videoCap2,
            danmakuCapture = dmCap2,
            startMediaMillis = 30_000L,
            preRollMillis = 15_000L,
            postMillis = 20_000L,
            startedWallMillis = 130_000L,
            viaHotkey = false,
        )
        feedVideoRange(videoBuffer2, 31_000L, 36_000L)
        dmBuffer2.append(chat(35_000L, text = "manual-before-offline"))
        assertEquals(
            ManualForwardSealReason.STREAM_STALLED,
            manual2.evaluateTick(36_000L, 141_000L, streamActive = false).sealReason,
        )
        assertEquals(
            ManualForwardSealReason.WALL_CLOCK_TIMEOUT,
            manual2.evaluateTick(36_000L, 130_000L + 35_001L, streamActive = true).sealReason,
        )
        val rescued2 = checkNotNull(
            sealManualCaptureBuffers(videoBuffer2, dmBuffer2, null, manual2, ManualForwardSealReason.SESSION_ENDED),
        )
        videoBuffer2.close(36_000L)
        try {
            assertEquals(ManualForwardSealReason.SESSION_ENDED, rescued2.sealReason)
            assertEquals(36_000L, rescued2.snapshot.sliceEndOutTs)
            assertTrue(rescued2.snapshot.pinnedFiles.all { it.isFile })
            assertTrue(rescued2.danmaku.any { it.text == "manual-before-offline" })
        } finally {
            rescued2.snapshot.release()
        }
        assertTrue(dir2.listFiles().orEmpty().isEmpty())

        // 场景三：与 activeSurgeCapture 并行互不冲突，重复开启被拒绝，关闭自动保存仅取消激增续录而不影响手动前瞻。
        val dir3 = temp.newFolder()
        val videoBuffer3 = ReplayChunkBuffer(dir3, windowMillis = 30_000L, targetChunkMillis = 1_000L)
        val dmBuffer3 = ReplayDanmakuBuffer(windowMillis = 30_000L)
        val detector3 = ReplayDanmakuSurgeDetector(warmupMillis = 0L, minBufferedMillis = 0L)
        videoBuffer3.onTag(avcConfig(), 0L, 100_000L)
        feedVideoRange(videoBuffer3, 0L, 30_000L)
        val surgeTrigger = triggerSurge(detector3, dmBuffer3, atStartMs = 29_000L, bufferedMillis = 30_000L)
        val surgeVideoCap = checkNotNull(videoBuffer3.beginPinnedCapture(15_000L))
        val surgeSession = SurgePostRollSession(
            videoCapture = surgeVideoCap,
            danmakuCapture = dmBuffer3.beginPinnedCapture(surgeVideoCap.startOutTs),
            trigger = surgeTrigger,
            preRollMillis = 15_000L,
            postMillis = 20_000L,
            smartExtend = true,
            maxPostMillis = 60_000L,
            startedWallMillis = 100_000L,
        ).apply { job = Job() }

        val key3 = "bilibili:test-manual-coexist"
        try {
            ReplayController.configure(
                replaySurgePreSeconds = { 15 },
                replaySurgePostSeconds = { 0 }, // 自动后置为 0 时手动前瞻仍默认 20s
            )
            ReplayController.installBufferingHandleForTest(
                key = key3,
                bufferDir = dir3,
                buffer = videoBuffer3,
                danmakuBuffer = dmBuffer3,
                surgeDetector = detector3,
                targetWindowSeconds = 60,
                latestOutTs = 30_000L,
                activeSurgeCapture = surgeSession,
            )

            assertTrue(ReplayController.startManualForwardCapture(key3, viaHotkey = false))
            val bothActive = checkNotNull(ReplayController.session(key3))
            assertTrue("自动激增续录应保持活跃", bothActive.surgeCapturing)
            assertTrue("手动前瞻抓拍应同时活跃", bothActive.manualCapturing)
            assertEquals(20, bothActive.manualCaptureTargetSeconds)
            assertFalse("进行中重复发起手动前瞻应返回 false", ReplayController.startManualForwardCapture(key3))

            // 关闭自动激增保存：仅取消 surgeCapturing，不得干扰手动前瞻抓拍！
            ReplayController.applyConfigUpdate(
                globalDurationSeconds = 60,
                maxBufferBytes = MonitorConfig.DEFAULT_REPLAY_MAX_BUFFER_BYTES,
                autoSaveOnDanmakuSurge = false,
            )
            val afterDisableSurge = checkNotNull(ReplayController.session(key3))
            assertFalse(afterDisableSurge.surgeCapturing)
            assertTrue("关闭自动保存不应中断用户的手动前瞻抓拍", afterDisableSurge.manualCapturing)
            assertNotNull(ReplayController.activeManualCaptureForTest(key3))
        } finally {
            ReplayController.removeTestHandle(key3)
            ReplayController.configure()
            videoBuffer3.close(30_000L)
        }
        assertTrue(dir3.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `ReplayExporter writes highlight SessionMeta fields and auto-generates AUTO_PEAK markers`() {
        val ffmpeg = availableFfmpeg()
        val source = syntheticFlv(ffmpeg)
        val recordingsRoot = temp.newFolder("recordings")
        val workRoot = temp.newFolder("work-root")

        val danmakuItems = buildList {
            add(chat(2_000L, text = "正常聊天", uid = 1L))
            add(chat(8_000L, text = "打招呼", uid = 2L))
            // 15 秒处形成明显高能弹幕峰值。
            for (i in 0 until 8) {
                add(chat(14_600L + i * 100L, text = if (i % 2 == 0) "666" else "卧槽太秀了", uid = (10 + i).toLong()))
            }
            add(chat(26_000L, text = "尾声", uid = 3L))
        }

        val releases = AtomicInteger()
        val surgeOutcome = ReplayExporter.exportSnapshot(
            snapshot = ReplaySnapshot(
                pinnedFiles = listOf(source),
                memoryTailChunks = emptyList(),
                sliceStartOutTs = 0L,
                sliceEndOutTs = 30_000L,
                sliceStartWallMillis = 1_700_000_000_000L,
                hasVideo = true,
                audioOnly = false,
                release = { releases.incrementAndGet(); Unit },
            ),
            danmakuItems = danmakuItems,
            metadata = ReplayExportMetadata(
                platform = PlatformId.BILIBILI,
                roomId = "21452505",
                anchorName = "高能主播",
                displayName = "高能主播",
                roomTitle = "名场面回放",
                qualityLabel = "原画",
                automatic = true,
                replayTrigger = SessionMeta.REPLAY_TRIGGER_SURGE,
                replayPeakRatio = 4.8,
                replayPeakBurstCount = 26,
                replayHighlightScore = 6.25,
                autoPeakBookmarks = true,
                fallbackPeakOffsetMillis = 15_000L,
            ),
            ffmpegPath = ffmpeg,
            recordingsRoot = recordingsRoot,
            workRoot = workRoot,
            zone = TimeZone.getTimeZone("UTC"),
        ).getOrThrow()

        assertEquals(1, releases.get())
        val surgeMeta = checkNotNull(SessionMetaStore.read(surgeOutcome.sessionDir))
        assertTrue(surgeMeta.instantReplay)
        assertEquals(SessionMeta.REPLAY_TRIGGER_SURGE, surgeMeta.replayTrigger)
        assertEquals(4.8, checkNotNull(surgeMeta.replayPeakRatio), 1e-6)
        assertEquals(26, surgeMeta.replayPeakBurstCount)
        assertEquals(6.25, checkNotNull(surgeMeta.replayHighlightScore), 1e-6)

        assertTrue("应生成 markers.json", SessionMarkerStore.fileIn(surgeOutcome.sessionDir).isFile)
        val markers = SessionMarkerStore.read(surgeOutcome.sessionDir)
        assertTrue("应自动提取至少 1 个高能峰值书签", markers.isNotEmpty())
        assertTrue("自动提取书签来源必须为 AUTO_PEAK", markers.all { it.source == MarkerSource.AUTO_PEAK })
        assertTrue("AUTO_PEAK 书签不应标记为用户手动书签", markers.none { it.isManualUserMarker })
        assertTrue(
            "峰值书签应前置反应时间落在 11s..15s 附近，实际=${markers.first().positionMillis}",
            markers.first().positionMillis in 11_000L..15_000L,
        )

        // 关闭 autoPeakBookmarks 时不写 markers.json，仅记录手动触发元数据。
        val manualOutcome = ReplayExporter.exportSnapshot(
            snapshot = ReplaySnapshot(
                pinnedFiles = listOf(source),
                memoryTailChunks = emptyList(),
                sliceStartOutTs = 0L,
                sliceEndOutTs = 30_000L,
                sliceStartWallMillis = 1_700_000_060_000L,
                hasVideo = true,
                audioOnly = false,
                release = {},
            ),
            danmakuItems = danmakuItems,
            metadata = ReplayExportMetadata(
                platform = PlatformId.BILIBILI,
                roomId = "21452505",
                anchorName = "高能主播",
                replayTrigger = SessionMeta.REPLAY_TRIGGER_MANUAL,
                autoPeakBookmarks = false,
            ),
            ffmpegPath = ffmpeg,
            recordingsRoot = recordingsRoot,
            workRoot = workRoot,
            zone = TimeZone.getTimeZone("UTC"),
        ).getOrThrow()

        val manualMeta = checkNotNull(SessionMetaStore.read(manualOutcome.sessionDir))
        assertEquals(SessionMeta.REPLAY_TRIGGER_MANUAL, manualMeta.replayTrigger)
        assertNull(manualMeta.replayPeakRatio)
        assertNull(manualMeta.replayPeakBurstCount)
        assertNull(manualMeta.replayHighlightScore)
        assertFalse(SessionMarkerStore.fileIn(manualOutcome.sessionDir).exists())
        assertTrue(SessionMarkerStore.read(manualOutcome.sessionDir).isEmpty())
    }

    @Test
    fun `new ReplayController providers, ReplaySession manual fields, and gift recording decoupling behave as expected`() {
        try {
            ReplayController.configure(
                replaySurgeSmartScoring = { false },
                replaySurgeBitrateLagCompensation = { false },
                replaySurgeQuietTailSeconds = { 15 },
                replaySurgeAutoBookmarks = { false },
                replayManualIncrementalSave = { false },
                replayHotkeyAction = { ReplayHotkeyAction.FORWARD_CAPTURE },
                replayManualForwardPreSeconds = { 12 },
                replayManualForwardPostSeconds = { 7 },
                replayManualIncrementalOverlapSeconds = { 0 },
                replaySurgeBitrateLagMaxSeconds = { 18 },
            )
            assertFalse(provider<Boolean>("replaySurgeSmartScoringProvider")())
            assertFalse(provider<Boolean>("replaySurgeBitrateLagCompensationProvider")())
            assertEquals(15, provider<Int>("replaySurgeQuietTailSecondsProvider")())
            assertFalse(provider<Boolean>("replaySurgeAutoBookmarksProvider")())
            assertFalse(provider<Boolean>("replayManualIncrementalSaveProvider")())
            assertEquals(ReplayHotkeyAction.FORWARD_CAPTURE, provider<ReplayHotkeyAction>("replayHotkeyActionProvider")())
            assertEquals(12, provider<Int>("replayManualForwardPreSecondsProvider")())
            assertEquals(7, provider<Int>("replayManualForwardPostSecondsProvider")())
            assertEquals(0, provider<Int>("replayManualIncrementalOverlapSecondsProvider")())
            assertEquals(18, provider<Int>("replaySurgeBitrateLagMaxSecondsProvider")())

            ReplayController.applyConfigUpdate(
                globalDurationSeconds = MonitorConfig.DEFAULT_REPLAY_DURATION_SECONDS,
                maxBufferBytes = MonitorConfig.DEFAULT_REPLAY_MAX_BUFFER_BYTES,
                surgeSmartScoring = true,
                surgeBitrateLagCompensation = true,
                surgeQuietTailSeconds = 99, // 超出上限，应清洗为 60
                surgeAutoBookmarks = true,
                manualIncrementalSave = true,
                hotkeyAction = ReplayHotkeyAction.INSTANT_BACKTRACK,
                manualForwardPreSeconds = 0, // 0 = 跟随回溯时长
                manualForwardPostSeconds = 999, // 超出上限，应清洗为 300
                manualIncrementalOverlapSeconds = 99, // 超出上限，应清洗为 30
                surgeBitrateLagMaxSeconds = 1, // 低于下限，应清洗为 2
            )
            assertTrue(provider<Boolean>("replaySurgeSmartScoringProvider")())
            assertTrue(provider<Boolean>("replaySurgeBitrateLagCompensationProvider")())
            assertEquals(MonitorConfig.MAX_REPLAY_SURGE_QUIET_TAIL_SECONDS, provider<Int>("replaySurgeQuietTailSecondsProvider")())
            assertTrue(provider<Boolean>("replaySurgeAutoBookmarksProvider")())
            assertTrue(provider<Boolean>("replayManualIncrementalSaveProvider")())
            assertEquals(ReplayHotkeyAction.INSTANT_BACKTRACK, provider<ReplayHotkeyAction>("replayHotkeyActionProvider")())
            assertEquals(0, provider<Int>("replayManualForwardPreSecondsProvider")())
            assertEquals(MonitorConfig.MAX_REPLAY_MANUAL_FORWARD_POST_SECONDS, provider<Int>("replayManualForwardPostSecondsProvider")())
            assertEquals(MonitorConfig.MAX_REPLAY_MANUAL_INCREMENTAL_OVERLAP_SECONDS, provider<Int>("replayManualIncrementalOverlapSecondsProvider")())
            assertEquals(MonitorConfig.MIN_REPLAY_SURGE_BITRATE_LAG_MAX_SECONDS, provider<Int>("replaySurgeBitrateLagMaxSecondsProvider")())

            val session = ReplaySession(key = "bilibili:2", platform = PlatformId.BILIBILI, roomInput = "2")
            assertFalse(session.manualCapturing)
            assertEquals(0, session.manualCaptureElapsedSeconds)
            assertEquals(0, session.manualCaptureTargetSeconds)

            // 验证礼物录盘过滤与激增检测解耦：关闭 recordDanmakuGift 时礼物不写入弹幕缓冲，但付费高价值礼物仍可进检测器。
            val paidGift = DanmakuItem(
                atMillis = 25_000L,
                text = "投喂大礼物",
                user = "boss",
                uid = 99L,
                kind = DanmakuKind.GIFT,
                price = 50,
                gift = GiftMeta(
                    sourcePlatform = "bilibili",
                    giftId = 1,
                    giftName = "超级火箭",
                    count = 1,
                    coinType = "gold",
                    totalCoin = 50_000,
                ),
            )
            assertFalse(
                shouldRecordReplayDanmakuItem(
                    item = paidGift,
                    allowGift = false,
                    minGiftPriceRmb = 1,
                    allowSuperChat = true,
                ),
            )
            val detector = ReplayDanmakuSurgeDetector(
                sessionPlatform = PlatformId.BILIBILI,
                smartScoringEnabled = true,
            )
            assertTrue("即使不录礼物进弹幕文件，高价值付费礼物仍应被智能检测器识别", detector.isSurgeEligible(paidGift))
        } finally {
            ReplayController.configure()
        }
    }

    @Test
    fun `startManualForwardCapture uses independent manual forward pre and post durations decoupled from surge config`() {
        val dir = temp.newFolder()
        val videoBuffer = ReplayChunkBuffer(dir, windowMillis = 90_000L, targetChunkMillis = 1_000L)
        videoBuffer.onTag(avcConfig(), 0L, 100_000L)
        feedVideoRange(videoBuffer, 0L, 90_000L)

        val key = "bilibili:test-manual-forward-independent"
        try {
            // 前瞻抓拍始终完整沿用房间回溯缓存时长 (90s)，不再被旧的独立前留字段截断；后录按独立设置 5s 生效
            ReplayController.configure(
                replaySurgePreSeconds = { 15 },
                replaySurgePostSeconds = { 0 },
                replayManualForwardPreSeconds = { 12 },
                replayManualForwardPostSeconds = { 5 },
            )
            ReplayController.installBufferingHandleForTest(
                key = key,
                bufferDir = dir,
                buffer = videoBuffer,
                targetWindowSeconds = 90,
                latestOutTs = 90_000L,
            )

            assertTrue(ReplayController.startManualForwardCapture(key, viaHotkey = false))
            val capture1 = checkNotNull(ReplayController.activeManualCaptureForTest(key))
            assertEquals(90_000L, capture1.preRollMillis)
            assertEquals(5_000L, capture1.postMillis)
            assertEquals(5, ReplayController.session(key)?.manualCaptureTargetSeconds)
            ReplayController.removeTestHandle(key)

            // 热更新：后录改为 45s；前瞻前留仍完整保持 90s 回溯缓存时长
            ReplayController.applyConfigUpdate(
                globalDurationSeconds = 90,
                maxBufferBytes = MonitorConfig.DEFAULT_REPLAY_MAX_BUFFER_BYTES,
                surgePreSeconds = 15,
                surgePostSeconds = 10,
                manualForwardPreSeconds = 0,
                manualForwardPostSeconds = 45,
            )
            ReplayController.installBufferingHandleForTest(
                key = key,
                bufferDir = dir,
                buffer = videoBuffer,
                targetWindowSeconds = 90,
                latestOutTs = 90_000L,
            )

            assertTrue(ReplayController.startManualForwardCapture(key, viaHotkey = true))
            val capture2 = checkNotNull(ReplayController.activeManualCaptureForTest(key))
            assertEquals(90_000L, capture2.preRollMillis)
            assertEquals(45_000L, capture2.postMillis)
            assertEquals(45, ReplayController.session(key)?.manualCaptureTargetSeconds)
        } finally {
            ReplayController.removeTestHandle(key)
            ReplayController.configure()
            videoBuffer.close(90_000L)
        }
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `per-room surge overrides isolate hot config updates across concurrent buffering rooms`() {
        val dirA = temp.newFolder()
        val dirB = temp.newFolder()
        val videoA = ReplayChunkBuffer(dirA, windowMillis = 60_000L, targetChunkMillis = 1_000L)
        val videoB = ReplayChunkBuffer(dirB, windowMillis = 60_000L, targetChunkMillis = 1_000L)
        val dmA = ReplayDanmakuBuffer(60_000L)
        val dmB = ReplayDanmakuBuffer(60_000L)
        videoA.onTag(avcConfig(), 0L, 100_000L)
        videoB.onTag(avcConfig(), 0L, 100_000L)
        feedVideoRange(videoA, 0L, 6_000L)
        feedVideoRange(videoB, 0L, 6_000L)

        val detectorA = ReplayDanmakuSurgeDetector(
            enabled = true,
            cooldownSeconds = 10,
            warmupMillis = 0L,
            minBufferedMillis = 0L,
            minCollectorWarmupMillis = 0L,
            customEnabled = true,
            customParams = ReplaySurgeParams(5, 8, 2.5),
        )
        val detectorB = ReplayDanmakuSurgeDetector(
            enabled = true,
            cooldownSeconds = 10,
            warmupMillis = 0L,
            minBufferedMillis = 0L,
            minCollectorWarmupMillis = 0L,
            customEnabled = true,
            customParams = ReplaySurgeParams(5, 8, 2.5),
        )
        dmA.append(chat(2_500L, text = "a-pre"))
        dmB.append(chat(2_500L, text = "b-pre"))
        val trigA = triggerSurge(detectorA, dmA, atStartMs = 4_000L, bufferedMillis = 5_000L)
        val trigB = triggerSurge(detectorB, dmB, atStartMs = 4_000L, bufferedMillis = 5_000L)
        val capA = checkNotNull(videoA.beginPinnedCapture(3_000L))
        val capB = checkNotNull(videoB.beginPinnedCapture(3_000L))
        val jobA = Job()
        val jobB = Job()
        val surgeA = SurgePostRollSession(
            videoCapture = capA,
            danmakuCapture = dmA.beginPinnedCapture(capA.startOutTs),
            trigger = trigA,
            preRollMillis = 3_000L,
            postMillis = 20_000L,
            smartExtend = true,
            maxPostMillis = 60_000L,
            startedWallMillis = 100_000L,
        ).apply { job = jobA }
        val surgeB = SurgePostRollSession(
            videoCapture = capB,
            danmakuCapture = dmB.beginPinnedCapture(capB.startOutTs),
            trigger = trigB,
            preRollMillis = 3_000L,
            postMillis = 20_000L,
            smartExtend = true,
            maxPostMillis = 60_000L,
            startedWallMillis = 100_000L,
        ).apply { job = jobB }

        val keyA = "bilibili:room-surge-a"
        val keyB = "bilibili:room-surge-b"
        try {
            ReplayController.installBufferingHandleForTest(
                key = keyA,
                bufferDir = dirA,
                buffer = videoA,
                danmakuBuffer = dmA,
                surgeDetector = detectorA,
                latestOutTs = 6_000L,
                activeSurgeCapture = surgeA,
            )
            ReplayController.installBufferingHandleForTest(
                key = keyB,
                bufferDir = dirB,
                buffer = videoB,
                danmakuBuffer = dmB,
                surgeDetector = detectorB,
                latestOutTs = 6_000L,
                activeSurgeCapture = surgeB,
            )

            // 热更新：仅房间 A 单独关闭自动抓拍，仅房间 B 使用较低门槛（3s >= 4条, 1.5倍）
            val policyMap = mapOf(
                keyA to PerRoomSurgePolicy(autoSave = SWITCH_OFF),
                keyB to PerRoomSurgePolicy(
                    autoSave = SWITCH_ON,
                    customEnabled = true,
                    params = ReplaySurgeParams(windowSeconds = 3, minBurstCount = 4, minMultiplier = 1.5),
                ),
            )
            ReplayController.applyConfigUpdate(
                globalDurationSeconds = 60,
                maxBufferBytes = 0L,
                autoSaveOnDanmakuSurge = true,
                surgeCustomEnabled = true,
                surgeWindowSeconds = 8,
                surgeMinBurstCount = 20,
                surgeMinMultiplier = 4.0,
                surgeCooldownSeconds = 10,
                perRoomSurgeByKey = policyMap,
            )

            // 房间 A 在途抓拍已取消且不再触发；房间 B 保持在途抓拍不受影响且立刻按 4 条门槛生效
            assertTrue("Room A active surge capture must cancel on per-room off", surgeA.sealedOnce.get())
            assertTrue("Room A monitor job must be cancelled", jobA.isCancelled)
            assertFalse("Room A session surgeCapturing must reset", ReplayController.session(keyA)?.surgeCapturing == true)
            assertFalse("Room B active surge capture must stay running", surgeB.sealedOnce.get())
            assertTrue("Room B monitor job must stay active", jobB.isActive)
            assertTrue("Room B session surgeCapturing must remain true", ReplayController.session(keyB)?.surgeCapturing == true)

            val disabledDecision = detectorA.onDanmaku(
                item = chat(30_000L, text = "burst", uid = 10L),
                bufferedMillis = 30_000L,
                isBuffering = true,
                savingCount = 0,
                targetWindowMillis = 60_000L,
            )
            assertEquals(Decision.Ignored(IgnoreReason.DISABLED, 30_000L), disabledDecision)

            // 推进房间 B 至冷却期外（10s+）喂 4 条 3 秒内弹幕 -> 立即触发，证明每间房独立门槛热生效
            var roomBTriggered = false
            for (i in 0 until 4) {
                val res = detectorB.onDanmaku(
                    item = chat(20_000L + i * 300L, text = "b-$i", uid = 20L + i),
                    bufferedMillis = 25_000L,
                    isBuffering = true,
                    savingCount = 0,
                    targetWindowMillis = 60_000L,
                )
                if (res is Decision.Triggered) roomBTriggered = true
            }
            assertTrue("Room B must hot-reload its custom 4-message threshold", roomBTriggered)
        } finally {
            ReplayController.removeTestHandle(keyA)
            ReplayController.removeTestHandle(keyB)
            ReplayController.configure()
            videoA.close(6_000L)
            videoB.close(6_000L)
        }
    }

    @Test
    fun `per-room autoSave override governs startSurgePostRollCapture and auto saveReplay regardless of global switch`(): Unit = runBlocking {
        val dirOn = temp.newFolder()
        val dirOff = temp.newFolder()
        val recordingsRoot = RecordingStorage.root()
        val videoOn = ReplayChunkBuffer(dirOn, windowMillis = 60_000L, targetChunkMillis = 1_000L)
        val videoOff = ReplayChunkBuffer(dirOff, windowMillis = 60_000L, targetChunkMillis = 1_000L)
        val dmOn = ReplayDanmakuBuffer(windowMillis = 60_000L, sessionPlatform = PlatformId.BILIBILI)
        val dmOff = ReplayDanmakuBuffer(windowMillis = 60_000L, sessionPlatform = PlatformId.BILIBILI)
        videoOn.onTag(avcConfig(), 0L, 100_000L)
        videoOff.onTag(avcConfig(), 0L, 100_000L)
        feedVideoRange(videoOn, 0L, 40_000L)
        feedVideoRange(videoOff, 0L, 40_000L)
        dmOn.append(chat(35_000L, text = "pre-on"))
        dmOff.append(chat(35_000L, text = "pre-off"))

        val detectorOn = ReplayDanmakuSurgeDetector(
            enabled = true,
            cooldownSeconds = 10,
            warmupMillis = 0L,
            minBufferedMillis = 0L,
            minCollectorWarmupMillis = 0L,
            customEnabled = true,
            customParams = ReplaySurgeParams(5, 8, 2.5),
        )
        val detectorOff = ReplayDanmakuSurgeDetector(
            enabled = true,
            cooldownSeconds = 10,
            warmupMillis = 0L,
            minBufferedMillis = 0L,
            minCollectorWarmupMillis = 0L,
            customEnabled = true,
            customParams = ReplaySurgeParams(5, 8, 2.5),
        )
        val trigOn = triggerSurge(detectorOn, dmOn, atStartMs = 38_000L, count = 8, stepMs = 150L, bufferedMillis = 40_000L)
        val trigOff = triggerSurge(detectorOff, dmOff, atStartMs = 38_000L, count = 8, stepMs = 150L, bufferedMillis = 40_000L)
        val policy = SurgePostRollPolicy(preSeconds = 10, postSeconds = 15, smartExtend = false, maxPostSeconds = 30)
        val keyOn = "bilibili:room-force-on"
        val keyOff = "bilibili:room-force-off"
        val missingFfmpeg = File(temp.root, "missing-ffmpeg").absolutePath

        try {
            RecordingStorage.setRootDirectory(temp.newFolder("recordings"))

            // 场景 1：全局自动保存关闭，单间热更新策略显式 SWITCH_ON（覆盖初始 SWITCH_OFF）-> 立即自动保存与激增续录均必须放行
            ReplayController.configure(
                ffmpegPath = { missingFfmpeg },
                replayAutoSaveOnDanmakuSurge = { false },
                perRoomSurgePolicyByKey = { mapOf(keyOn to PerRoomSurgePolicy(autoSave = SWITCH_ON)) },
            )
            ReplayController.installBufferingHandleForTest(
                key = keyOn,
                bufferDir = dirOn,
                buffer = videoOn,
                danmakuBuffer = dmOn,
                surgeDetector = null, // 避免测试占位无真实推流时 500ms 监测 tick 抢先触发断流封口
                targetWindowSeconds = 60,
                latestOutTs = 40_000L,
                initialSurgePolicy = PerRoomSurgePolicy(autoSave = SWITCH_OFF),
            )

            assertTrue(
                "Room with SWITCH_ON overriding initial SWITCH_OFF must allow autoTriggered saveReplay when global auto-save is off",
                ReplayController.saveReplay(keyOn, autoTriggered = true),
            )
            withTimeout(10_000L) {
                while (ReplayController.activeExportCount > 0 || (ReplayController.session(keyOn)?.savingCount ?: 0) > 0) {
                    delay(20L)
                }
            }

            assertTrue(
                "Room with SWITCH_ON must start surge post-roll capture even when global auto-save is off",
                ReplayController.startSurgePostRollCaptureForTest(
                    key = keyOn,
                    trigger = trigOn,
                    preRollMillis = 10_000L,
                    policy = policy,
                    lastTagAtMillis = AtomicLong(System.currentTimeMillis()),
                ),
            )
            assertNotNull("Forced-on room must have activeSurgeCapture", ReplayController.activeSurgeCaptureForTest(keyOn))
            assertTrue("Forced-on room session must mark surgeCapturing", ReplayController.session(keyOn)?.surgeCapturing == true)

            // 场景 2：全局自动保存开启，单间热更新策略显式 SWITCH_OFF（覆盖初始 SWITCH_ON）-> 必须拒绝续录与自动触发保存
            ReplayController.configure(
                ffmpegPath = { missingFfmpeg },
                replayAutoSaveOnDanmakuSurge = { true },
                perRoomSurgePolicyByKey = { mapOf(keyOff to PerRoomSurgePolicy(autoSave = SWITCH_OFF)) },
            )
            ReplayController.installBufferingHandleForTest(
                key = keyOff,
                bufferDir = dirOff,
                buffer = videoOff,
                danmakuBuffer = dmOff,
                surgeDetector = null,
                targetWindowSeconds = 60,
                latestOutTs = 40_000L,
                initialSurgePolicy = PerRoomSurgePolicy(autoSave = SWITCH_ON),
            )

            assertFalse(
                "Room with SWITCH_OFF must reject surge post-roll capture even when global auto-save is on",
                ReplayController.startSurgePostRollCaptureForTest(
                    key = keyOff,
                    trigger = trigOff,
                    preRollMillis = 10_000L,
                    policy = policy,
                    lastTagAtMillis = AtomicLong(System.currentTimeMillis()),
                ),
            )
            assertNull("Forced-off room must keep activeSurgeCapture null", ReplayController.activeSurgeCaptureForTest(keyOff))
            assertFalse("Forced-off room must reject autoTriggered saveReplay", ReplayController.saveReplay(keyOff, autoTriggered = true))
            assertEquals("Rejected room must not enqueue background exports", 0, ReplayController.activeExportCount)
            assertFalse("Forced-off room session must keep surgeCapturing false", ReplayController.session(keyOff)?.surgeCapturing == true)
        } finally {
            try {
                withTimeout(10_000L) {
                    while (ReplayController.activeExportCount > 0) delay(20L)
                }
            } finally {
                ReplayController.removeTestHandle(keyOn)
                ReplayController.removeTestHandle(keyOff)
                ReplayController.configure()
                RecordingStorage.setRootDirectory(recordingsRoot)
                videoOn.close(40_000L)
                videoOff.close(40_000L)
            }
        }
    }

    @Test
    fun `zero-baseline cold room post-roll tracks finite peakRatio and peakHighlightScore monotonically`() {
        val dir = temp.newFolder()
        val videoBuffer = ReplayChunkBuffer(dir, windowMillis = 30_000L, targetChunkMillis = 1_000L)
        val dmBuffer = ReplayDanmakuBuffer(windowMillis = 30_000L, sessionPlatform = PlatformId.BILIBILI)
        val detector = ReplayDanmakuSurgeDetector(
            sessionPlatform = PlatformId.BILIBILI,
            warmupMillis = 0L,
            minBufferedMillis = 0L,
            minCollectorWarmupMillis = 0L,
            customEnabled = true,
            customParams = ReplaySurgeParams(windowSeconds = 5, minBurstCount = 4, minMultiplier = 3.0),
            smartScoringEnabled = true,
        )
        videoBuffer.onTag(avcConfig(), 0L, 100_000L)
        feedVideoRange(videoBuffer, 0L, 30_000L)
        // 无历史弹幕直接 4 条起爆（0 基线触发），effectiveBaselineRatePerSec 有限且 peakRatio 严格有限
        val trigger = triggerSurge(detector, dmBuffer, atStartMs = 20_000L, count = 4, stepMs = 200L, bufferedMillis = 25_000L)
        assertEquals(0.0, trigger.baselineRatePerSec, 1e-6)
        assertTrue(trigger.effectiveBaselineRatePerSec > 0.0 && trigger.effectiveBaselineRatePerSec.isFinite())

        val videoCap = checkNotNull(videoBuffer.beginPinnedCapture(10_000L))
        val dmCap = dmBuffer.beginPinnedCapture(videoCap.startOutTs)
        val startedWall = 200_000L
        val session = SurgePostRollSession(
            videoCapture = videoCap,
            danmakuCapture = dmCap,
            trigger = trigger,
            preRollMillis = 10_000L,
            postMillis = 20_000L,
            smartExtend = true,
            maxPostMillis = 60_000L,
            startedWallMillis = startedWall,
        )
        try {
            val initialRatio = session.peakRatio
            val initialScore = session.peakHighlightScore
            assertTrue(initialRatio.isFinite() && initialRatio >= 3.0)
            assertTrue(initialScore.isFinite() && initialScore >= initialRatio)

            // 续录期内更高弹幕潮（12 条）：peakRatio 与 peakHighlightScore 必须单调升高且保持有限值。
            repeat(12) { i ->
                val item = chat(24_000L + i * 150L, text = "高能$i", uid = (i + 100).toLong())
                dmBuffer.append(item)
                detector.onDanmaku(item, bufferedMillis = 30_000L, savingCount = 1)
            }
            feedVideoRange(videoBuffer, 25_000L, 27_000L)
            session.evaluateTick(
                nowMediaMillis = 26_500L,
                nowWallMillis = startedWall + 5_000L,
                streamActive = true,
                surgeDetector = detector,
            )
            assertTrue("续录更密集弹幕潮应推高 peakRatio", session.peakRatio.isFinite() && session.peakRatio > initialRatio)
            assertTrue(
                "续录更密集弹幕潮应推高 peakHighlightScore",
                session.peakHighlightScore.isFinite() && session.peakHighlightScore > initialScore,
            )
        } finally {
            videoBuffer.cancelPinnedCapture(videoCap)
            dmCap?.let { dmBuffer.cancelPinnedCapture(it) }
            videoBuffer.close(30_000L)
        }
    }

    private fun availableFfmpeg(): String = FFmpegEngine.resolveFfmpegPath().also {
        assumeTrue("本机没有可用 FFmpeg", commandSucceeds(listOf(it, "-version")))
    }

    private fun syntheticFlv(ffmpeg: String): File {
        val source = File(temp.root, "surge-exporter-test.flv")
        val generated = commandSucceeds(
            listOf(
                ffmpeg, "-nostdin", "-hide_banner", "-loglevel", "error", "-y",
                "-f", "lavfi", "-i", "testsrc=size=160x120:rate=5:duration=1",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100:duration=1",
                "-pix_fmt", "yuv420p", "-c:v", "libx264", "-preset", "ultrafast", "-g", "5",
                "-c:a", "aac", "-shortest", "-f", "flv", source.absolutePath,
            ),
        )
        assertTrue("本机 FFmpeg 无法生成测试 FLV", generated && source.isFile && source.length() > 0L)
        return source
    }

    private fun commandSucceeds(command: List<String>): Boolean {
        val process = try {
            ProcessBuilder(command).redirectErrorStream(true).start()
        } catch (_: Exception) {
            return false
        }
        val drain = thread(isDaemon = true, name = "replay-surge-test-ffmpeg") {
            runCatching { process.inputStream.use { it.copyTo(java.io.OutputStream.nullOutputStream()) } }
        }
        return try {
            val finished = process.waitFor(30, TimeUnit.SECONDS)
            if (!finished) process.destroyForcibly()
            drain.join(1_000)
            finished && process.exitValue() == 0
        } catch (_: Exception) {
            false
        } finally {
            if (process.isAlive) {
                process.destroyForcibly()
                runCatching { process.waitFor(5, TimeUnit.SECONDS) }
            }
            runCatching { drain.join(1_000) }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> provider(fieldName: String): () -> T =
        ReplayController.javaClass.getDeclaredField(fieldName).apply { isAccessible = true }
            .get(ReplayController) as () -> T
}
