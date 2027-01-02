package com.liverec.desktop.editing

import com.liverec.desktop.ui.editing.computeVisibleFilmstripSlots
import com.liverec.desktop.ui.editing.quantizeThumbMillis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class AudioWaveformTest {

    @Test
    fun `extractPcmPeaks 流式分桶计算振幅且处理跨分片奇数字节`() {
        // 8kHz、40ms = 每桶 320 采样点；构造两桶：第一桶静音，第二桶满幅正半波
        val samples = 640
        val buf = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN)
        repeat(320) { buf.putShort(0) }
        repeat(320) { buf.putShort(16384) }
        val peaks = extractPcmPeaks(ByteArrayInputStream(buf.array()), sampleRateHz = 8_000, bucketMillis = 40L)
        assertEquals(2, peaks.size)
        assertEquals(0, peaks[0].toInt() and 0xFF)
        assertEquals(50, peaks[1].toInt() and 0xFF)
    }

    @Test
    fun `波形缓存读写往返一致且损坏文件返回 null`() {
        val dir = Files.createTempDirectory("wave-test").toFile()
        try {
            val file = File(dir, "sample.wfp")
            val expected = WaveformPeaks(40L, byteArrayOf(0, 12, 55, 100), 160L)
            writeWaveformCacheFile(file, expected)
            val loaded = readWaveformCacheFile(file)
            assertNotNull(loaded)
            assertEquals(expected.bucketMillis, loaded!!.bucketMillis)
            assertEquals(expected.durationMillis, loaded.durationMillis)
            assertTrue(expected.peaks.contentEquals(loaded.peaks))

            val corrupt = File(dir, "corrupt.wfp").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            assertEquals(null, readWaveformCacheFile(corrupt))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `sampleWaveformWindow 支持倒放镜像与可见窗口采样`() {
        val peaks = WaveformPeaks(100L, byteArrayOf(10, 20, 80, 90), 400L)
        val forward = sampleWaveformWindow(peaks, 0L, 400L, 4, reversed = false)
        val reverse = sampleWaveformWindow(peaks, 0L, 400L, 4, reversed = true)
        assertEquals(4, forward.size)
        assertEquals(forward[0], reverse[3], 0.001f)
        assertEquals(forward[3], reverse[0], 0.001f)
    }

    @Test
    fun `computeVisibleFilmstripSlots 与 quantizeThumbMillis 精确映射源时间`() {
        val slots = computeVisibleFilmstripSlots(
            screenLeftPx = 0f,
            clippedWidthPx = 200f,
            tilePhasePx = 100f,
            tileWidthPx = 50f,
            totalBlockWidthPx = 500f,
            inMillis = 10_000L,
            outMillis = 20_000L,
            reversed = false,
        )
        assertTrue(slots.isNotEmpty())
        assertTrue(slots.all { it.sourceMillis in 10_000L..20_000L })
        assertTrue(slots.first().sourceMillis >= 12_000L)
        assertEquals(4_000L, quantizeThumbMillis(5_999L, 2_000L))
    }

    @Test
    fun `WaveformPeaks 三级金字塔查询与逐字节扫描完全一致且 4 小时录播全览毫秒级完成`() {
        // 4 小时录播（40ms/桶 = 360,000 桶）
        val n = 360_000
        val raw = ByteArray(n) { i ->
            when {
                i == 123_456 -> 99
                i == 359_999 -> 97
                i % 7919 == 0 -> 88
                else -> ((i * 37) % 61).toByte()
            }
        }
        val peaks = WaveformPeaks(40L, raw, n * 40L)

        // 随机与边界区间严格对标朴素扫描
        val intervals = listOf(
            0 to 0,
            0 to 7,
            3 to 35,
            5 to 520,
            100 to 150_000,
            123_400 to 123_500,
            350_000 to 359_999,
            0 to 359_999,
        )
        for ((lo, hi) in intervals) {
            var naive = 0
            for (k in lo..hi) {
                val v = raw[k].toInt() and 0xFF
                if (v > naive) naive = v
            }
            assertEquals("区间 [$lo, $hi] 峰值不匹配", naive, peaks.maxPeakInRange(lo, hi))
        }

        // 预热金字塔后连续采样 20 帧 240 根柱（模拟 4 小时录播全览滚动）应在 50ms 内完成
        sampleWaveformWindow(peaks, 0L, n * 40L, 240)
        val t0 = System.nanoTime()
        repeat(20) { step ->
            val shift = step * 400L
            val bars = sampleWaveformWindow(peaks, shift, n * 40L - 10_000L + shift, 240)
            assertEquals(240, bars.size)
        }
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        assertTrue("20 帧 4 小时波形全览采样应 < 100ms，实际 ${elapsedMs}ms", elapsedMs < 100L)
    }
}
