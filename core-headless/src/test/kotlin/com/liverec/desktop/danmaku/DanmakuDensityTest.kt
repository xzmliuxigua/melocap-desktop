package com.liverec.desktop.danmaku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuDensityTest {

    @Test
    fun `空弹幕返回空列表而不是一排零`() {
        assertTrue(densityBuckets(emptyList(), 600_000L, 100).isEmpty())
    }

    @Test
    fun `总时长为零时返回空列表`() {
        assertTrue(densityBuckets(listOf(0L, 1000L), 0L, 100).isEmpty())
    }

    @Test
    fun `负总时长也不崩`() {
        assertTrue(densityBuckets(listOf(0L), -5L, 100).isEmpty())
    }

    @Test
    fun `峰值桶的 ratio 归一化为 1`() {
        // 10 分钟，分 10 桶（每桶 1 分钟）。第 3 分钟放 5 条，其余各 1 条
        val timestamps = buildList {
            repeat(5) { add(3 * 60_000L + it) }
            add(0L); add(60_000L); add(120_000L); add(240_000L)
        }
        val buckets = densityBuckets(timestamps, 600_000L, 10)
        assertEquals(10, buckets.size)
        assertEquals(1f, buckets[3].ratio, 0.0001f)
        assertEquals(5, buckets[3].count)
        assertEquals(0.2f, buckets[0].ratio, 0.0001f)
    }

    @Test
    fun `桶宽不会小于一秒`() {
        // 短场次：5 秒要分 100 桶，但桶宽应被抬到 1 秒，只分 5 桶
        val buckets = densityBuckets(listOf(0L, 2500L), 5_000L, 100)
        assertEquals(5, buckets.size)
        assertEquals(1_000L, buckets[0].endMillis - buckets[0].startMillis)
    }

    @Test
    fun `超长场次封顶到 maxBuckets`() {
        // 24 小时直播，要 5000 桶，应被压到 maxBuckets
        val total = 24 * 3600_000L
        val buckets = densityBuckets(listOf(0L, total / 2), total, 5000, maxBuckets = 600)
        assertTrue(buckets.size <= 600)
    }

    @Test
    fun `乱序与超出范围的时间戳不丢失`() {
        val timestamps = listOf(500_000L, -100L, 0L, 10_000_000L, 250_000L)
        val buckets = densityBuckets(timestamps, 600_000L, 10)
        assertEquals(5, buckets.sumOf { it.count })
    }

    @Test
    fun `单条弹幕也能出图`() {
        // 600s / 10 桶 = 每桶 60s，30s 落在第 0 桶
        val buckets = densityBuckets(listOf(30_000L), 600_000L, 10)
        assertEquals(1f, buckets[0].ratio, 0.0001f)
        assertEquals(1, buckets.sumOf { it.count })
    }

    @Test
    fun `densityBucketsFor 布局尺寸小于 48px 也不崩`() {
        val buckets = densityBucketsFor(listOf(0L), 60_000L, viewportPx = 10)
        assertTrue(buckets.isNotEmpty())
    }

    @Test
    fun `桶的起止时间连续无缝`() {
        val buckets = densityBuckets(listOf(0L, 300_000L), 600_000L, 20)
        for (i in 0 until buckets.size - 1) {
            assertEquals(buckets[i].endMillis, buckets[i + 1].startMillis)
        }
    }
}
