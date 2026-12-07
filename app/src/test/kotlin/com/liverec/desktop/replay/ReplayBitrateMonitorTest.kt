package com.liverec.desktop.replay

import com.liverec.desktop.recorder.Flv
import com.liverec.desktop.recorder.FlvTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayBitrateMonitorTest {

    private fun videoFrame(bytes: Int, keyframe: Boolean = false): FlvTag {
        val data = ByteArray(bytes.coerceAtLeast(2))
        data[0] = (if (keyframe) 0x17 else 0x27).toByte()
        data[1] = 1 // AVC NALU
        return FlvTag(Flv.TAG_VIDEO, 0L, data)
    }

    private fun videoConfig(bytes: Int = 512 * 1024): FlvTag {
        val data = ByteArray(bytes.coerceAtLeast(5))
        data[0] = 0x17
        data[1] = 0 // AVC sequence header
        return FlvTag(Flv.TAG_VIDEO, 0L, data)
    }

    private fun audioFrame(bytes: Int): FlvTag {
        val data = ByteArray(bytes.coerceAtLeast(2))
        data[0] = 0xAF.toByte()
        data[1] = 1
        return FlvTag(Flv.TAG_AUDIO, 0L, data)
    }

    private fun feedSecond(
        monitor: ReplayBitrateMonitor,
        sec: Int,
        totalBytes: Int,
        packets: Int = 10,
        keyframe: Boolean = false,
    ) {
        val perPacket = totalBytes / packets
        val remainder = totalBytes - perPacket * packets
        for (i in 0 until packets) {
            val size = perPacket + if (i == 0) remainder else 0
            monitor.onTag(
                tag = videoFrame(size, keyframe = keyframe && i == 0),
                outTs = sec * 1_000L + i * (1_000L / packets),
            )
        }
    }

    @Test
    fun `steady 2s and 3s GOP periodic keyframes never trigger false lag compensation`() {
        // 2 秒 GOP：偶数秒大关键帧 550 KB/s，奇数秒 P 帧 200 KB/s
        val gop2 = ReplayBitrateMonitor()
        for (sec in 0 until 60) {
            val isKeySec = sec % 2 == 0
            val kb = if (isKeySec) 550 else 200
            feedSecond(gop2, sec, kb * 1024, keyframe = isKeySec)
        }
        assertEquals(0L, gop2.suggestLagCompensationMillis(triggerMediaMillis = 60_000L))

        // 3 秒 GOP：每 3 秒一次大关键帧 800 KB/s，其余 2 秒 200 KB/s
        val gop3 = ReplayBitrateMonitor()
        for (sec in 0 until 60) {
            val isKeySec = sec % 3 == 0
            val kb = if (isKeySec) 800 else 200
            feedSecond(gop3, sec, kb * 1024, keyframe = isKeySec)
        }
        assertEquals(0L, gop3.suggestLagCompensationMillis(triggerMediaMillis = 60_000L))
    }

    @Test
    fun `two-second lookback includes second 98 but never second 99`() {
        for ((spikeSecond, expectedMillis) in listOf(98 to 2_000L, 99 to 0L)) {
            val monitor = ReplayBitrateMonitor()
            for (sec in 37..99) {
                feedSecond(monitor, sec, (if (sec == spikeSecond) 900 else 300) * 1024)
            }
            val compensation = monitor.suggestLagCompensationMillis(
                triggerMediaMillis = 100_000L,
                lookbackStartSec = 2,
                lookbackEndSec = 3,
            )
            assertEquals("码率峰出现在第 ${spikeSecond}s", expectedMillis, compensation)
        }
    }

    @Test
    fun `steady 6s GOP keyframe spikes never trigger lag compensation`() {
        val monitor = ReplayBitrateMonitor()
        for (sec in 0 until 70) {
            val keyframe = sec % 6 == 0
            feedSecond(monitor, sec, (if (keyframe) 1_000 else 200) * 1024, keyframe = keyframe)
        }
        assertEquals(0L, monitor.suggestLagCompensationMillis(triggerMediaMillis = 70_000L))
    }

    @Test
    fun `bitrate recovery from 100 to the prior 500 KB per sec is not a spike`() {
        val monitor = ReplayBitrateMonitor()
        for (sec in 0 until 70) {
            feedSecond(monitor, sec, (if (sec in 20 until 60) 100 else 500) * 1024)
        }
        assertEquals(0L, monitor.suggestLagCompensationMillis(triggerMediaMillis = 70_000L))
    }

    @Test
    fun `high-motion bitrate spike 6s before trigger returns accurate lag compensation`() {
        val monitor = ReplayBitrateMonitor()
        // 0..53s 平稳 300 KB/s（带 2s GOP 波动 360/240）
        for (sec in 0 until 54) {
            val kb = if (sec % 2 == 0) 360 else 240
            feedSecond(monitor, sec, kb * 1024, keyframe = sec % 2 == 0)
        }
        // 54..57s 团战高运动码率突增至 620 KB/s（触发前 6 秒起手）
        for (sec in 54..57) {
            feedSecond(monitor, sec, 620 * 1024)
        }
        // 58..59s 回落到平稳
        for (sec in 58..59) {
            feedSecond(monitor, sec, 300 * 1024)
        }

        val comp = monitor.suggestLagCompensationMillis(triggerMediaMillis = 60_000L)
        assertEquals("触发前 6 秒动作起手应准确返回 6 秒补偿", 6_000L, comp)
    }

    @Test
    fun `early spike clamps compensation to maxExtraMillis`() {
        val monitor = ReplayBitrateMonitor()
        for (sec in 0 until 50) {
            feedSecond(monitor, sec, 300 * 1024)
        }
        // 触发前 10 秒起手
        for (sec in 50..53) {
            feedSecond(monitor, sec, 650 * 1024)
        }
        for (sec in 54..59) {
            feedSecond(monitor, sec, 300 * 1024)
        }

        val comp = monitor.suggestLagCompensationMillis(
            triggerMediaMillis = 60_000L,
            lookbackStartSec = 2,
            lookbackEndSec = 10,
            maxExtraMillis = 8_000L,
        )
        assertEquals(8_000L, comp)
    }

    @Test
    fun `tiny absolute delta below 40 KB per sec does not trigger on low-bitrate streams`() {
        val monitor = ReplayBitrateMonitor()
        // 极低码率 50 KB/s -> 75 KB/s：倍率 1.5x 但绝对增幅仅 25 KB/s < 40 KB/s
        for (sec in 0 until 54) {
            feedSecond(monitor, sec, 50 * 1024)
        }
        for (sec in 54..57) {
            feedSecond(monitor, sec, 75 * 1024)
        }
        for (sec in 58..59) {
            feedSecond(monitor, sec, 50 * 1024)
        }
        assertEquals(0L, monitor.suggestLagCompensationMillis(triggerMediaMillis = 60_000L))
    }

    @Test
    fun `audio-only stream and video sequence headers are ignored and return zero`() {
        val monitor = ReplayBitrateMonitor()
        for (sec in 0 until 60) {
            val kb = if (sec in 54..57) 800 else 100
            monitor.onTag(audioFrame(kb * 1024), sec * 1_000L)
            if (sec in 54..57) {
                monitor.onTag(videoConfig(900 * 1024), sec * 1_000L + 100L)
            }
        }
        assertEquals(0L, monitor.suggestLagCompensationMillis(triggerMediaMillis = 60_000L))
    }

    @Test
    fun `onStreamReset clears accumulated buckets and prevents stale spike carryover`() {
        val monitor = ReplayBitrateMonitor()
        for (sec in 0 until 54) {
            feedSecond(monitor, sec, 300 * 1024)
        }
        for (sec in 54..57) {
            feedSecond(monitor, sec, 650 * 1024)
        }
        for (sec in 58..59) {
            feedSecond(monitor, sec, 300 * 1024)
        }
        assertTrue(monitor.suggestLagCompensationMillis(60_000L) >= 4_000L)

        monitor.onStreamReset()
        assertEquals(0L, monitor.suggestLagCompensationMillis(60_000L))

        // 重置后若不足 15 秒基线，仍应返回 0
        for (sec in 0 until 12) {
            feedSecond(monitor, sec, 600 * 1024)
        }
        assertEquals(0L, monitor.suggestLagCompensationMillis(12_000L))
    }

    @Test
    fun `insufficient video history below 15 baseline seconds returns zero`() {
        val monitor = ReplayBitrateMonitor()
        // 总共 22 秒视频（0..21s），触发在 22s，回溯 [12..20]，基线仅 [0..11] = 12 秒 < 15 秒
        for (sec in 0 until 16) {
            feedSecond(monitor, sec, 300 * 1024)
        }
        for (sec in 16..19) {
            feedSecond(monitor, sec, 700 * 1024)
        }
        for (sec in 20..21) {
            feedSecond(monitor, sec, 300 * 1024)
        }
        assertEquals(0L, monitor.suggestLagCompensationMillis(triggerMediaMillis = 22_000L))

        // 仅 10 秒视频数据同样返回 0
        val shortMonitor = ReplayBitrateMonitor()
        for (sec in 0 until 10) {
            feedSecond(shortMonitor, sec, 500 * 1024)
        }
        assertEquals(0L, shortMonitor.suggestLagCompensationMillis(triggerMediaMillis = 10_000L))
    }

    @Test
    fun `backward timestamp jump automatically discards stale buckets`() {
        val monitor = ReplayBitrateMonitor()
        for (sec in 0 until 60) {
            feedSecond(monitor, sec, 300 * 1024)
        }
        // 时间戳突然回退到 0 秒（模拟未触发 reset 的重连回绕），旧 60 秒桶应被清理。
        for (sec in 0 until 10) {
            feedSecond(monitor, sec, 700 * 1024)
        }
        assertEquals(0L, monitor.suggestLagCompensationMillis(triggerMediaMillis = 10_000L))
        assertEquals(0L, monitor.suggestLagCompensationMillis(triggerMediaMillis = 60_000L))
    }

    @Test
    fun `custom maxExtraMillis scales lookback window up to 20s and clamps shorter caps cleanly`() {
        val monitor = ReplayBitrateMonitor()
        // 0..83s 平稳 300 KB/s，84..88s 高能突增至 650 KB/s（早于 100s 触发 16 秒），89..99s 回落。
        for (sec in 0 until 84) {
            feedSecond(monitor, sec, 300 * 1024)
        }
        for (sec in 84..88) {
            feedSecond(monitor, sec, 650 * 1024)
        }
        for (sec in 89..99) {
            feedSecond(monitor, sec, 300 * 1024)
        }

        // 默认 8s 上限（自动回溯 10s）覆盖不到 16s 前的起手，返回 0。
        assertEquals(0L, monitor.suggestLagCompensationMillis(triggerMediaMillis = 100_000L))
        // 放宽到 18s 上限后自动扩展回溯窗口，精准识别 16s 前的动作起手。
        assertEquals(
            16_000L,
            monitor.suggestLagCompensationMillis(triggerMediaMillis = 100_000L, maxExtraMillis = 18_000L),
        )
        // 若上限为 15s（自动回溯 17s），找到 16s 起手后钳位到 15s。
        assertEquals(
            15_000L,
            monitor.suggestLagCompensationMillis(triggerMediaMillis = 100_000L, maxExtraMillis = 15_000L),
        )
        // 20s 满上限同样完整保留基线且不触发环形桶覆盖。
        val maxCapMonitor = ReplayBitrateMonitor()
        for (sec in 0 until 80) {
            feedSecond(maxCapMonitor, sec, 300 * 1024)
        }
        for (sec in 80..83) {
            feedSecond(maxCapMonitor, sec, 650 * 1024)
        }
        for (sec in 84..99) {
            feedSecond(maxCapMonitor, sec, 300 * 1024)
        }
        assertEquals(
            20_000L,
            maxCapMonitor.suggestLagCompensationMillis(triggerMediaMillis = 100_000L, maxExtraMillis = 20_000L),
        )

        // 收紧上限到 3s / 2s 时，6s 前的起手被准确钳位。
        val shortCapMonitor = ReplayBitrateMonitor()
        for (sec in 0 until 54) {
            feedSecond(shortCapMonitor, sec, 300 * 1024)
        }
        for (sec in 54..57) {
            feedSecond(shortCapMonitor, sec, 650 * 1024)
        }
        for (sec in 58..59) {
            feedSecond(shortCapMonitor, sec, 300 * 1024)
        }
        assertEquals(
            3_000L,
            shortCapMonitor.suggestLagCompensationMillis(triggerMediaMillis = 60_000L, maxExtraMillis = 3_000L),
        )
        assertEquals(
            2_000L,
            shortCapMonitor.suggestLagCompensationMillis(triggerMediaMillis = 60_000L, maxExtraMillis = 2_000L),
        )
    }
}
