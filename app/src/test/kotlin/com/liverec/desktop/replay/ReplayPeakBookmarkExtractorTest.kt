package com.liverec.desktop.replay

import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.GiftMeta
import com.liverec.desktop.platform.PlatformId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayPeakBookmarkExtractorTest {

    private fun chat(atMillis: Long, text: String = "普通弹幕", uid: Long = 1L) = DanmakuItem(
        atMillis = atMillis,
        text = text,
        user = "user-$uid",
        uid = uid,
        kind = DanmakuKind.CHAT,
    )

    private fun freeSilverGift(atMillis: Long, uid: Long = 10L) = DanmakuItem(
        atMillis = atMillis,
        text = "小心心 ×1",
        user = "fan-$uid",
        uid = uid,
        kind = DanmakuKind.GIFT,
        price = 0,
        gift = GiftMeta(
            sourcePlatform = "bilibili",
            giftId = 1,
            giftName = "小心心",
            count = 1,
            coinType = "silver",
            totalCoin = 0,
        ),
    )

    private fun paidSuperChat(atMillis: Long, price: Int = 100, uid: Long = 99L) = DanmakuItem(
        atMillis = atMillis,
        text = "大额醒目留言",
        user = "sc-$uid",
        uid = uid,
        kind = DanmakuKind.SUPER_CHAT,
        price = price,
        holdMillis = 30_000L,
    )

    private fun burstAt(centerMillis: Long, count: Int, text: String = "卧槽", stepMillis: Long = 50L): List<DanmakuItem> {
        val halfSpan = (count - 1) * stepMillis / 2L
        val start = centerMillis - halfSpan
        return (0 until count).map { i ->
            chat(atMillis = start + i * stepMillis, text = text, uid = (i + 1).toLong())
        }
    }

    @Test
    fun `non-positive duration or zero maxPeaks returns empty list`() {
        val items = burstAt(10_000L, 10)
        assertTrue(ReplayPeakBookmarkExtractor.extract(items, durationMillis = 0L, fallbackTriggerOffsetMillis = 0L).isEmpty())
        assertTrue(ReplayPeakBookmarkExtractor.extract(items, durationMillis = -5_000L, fallbackTriggerOffsetMillis = 1_000L).isEmpty())
        assertTrue(ReplayPeakBookmarkExtractor.extract(items, durationMillis = 60_000L, maxPeaks = 0).isEmpty())
    }

    @Test
    fun `single peak applies 2s reaction lead and concise unnumbered label`() {
        // 12 条弹幕对称分布在 30_000L 附近，重心恰为 30_000L，前置 2 秒落在 28_000L。
        val items = burstAt(centerMillis = 30_000L, count = 12)
        val peaks = ReplayPeakBookmarkExtractor.extract(
            danmakuItems = items,
            durationMillis = 60_000L,
            sessionPlatform = PlatformId.BILIBILI,
        )
        assertEquals(1, peaks.size)
        val peak = peaks.single()
        assertEquals(28_000L, peak.positionMillis)
        assertEquals(12, peak.burstCount)
        assertEquals("高能峰值 · 12条", peak.label)
    }

    @Test
    fun `lottery chant at 5s cannot outrank genuine excitement at 30s`() {
        val chant = List(25) { i -> chat(5_000L, text = "1", uid = (i + 1).toLong()) }
        val peaks = ReplayPeakBookmarkExtractor.extract(chant + burstAt(30_000L, 8), durationMillis = 60_000L)

        // 原始主峰为 30 秒，播放器书签仍按原契约前置 2 秒。
        assertEquals(listOf(28_000L), peaks.map { it.positionMillis })
        assertEquals(8, peaks.single().burstCount)
    }

    @Test
    fun `one viewer cannot turn varied neutral spam into a qualified peak`() {
        val spam = List(25) { i -> chat(5_000L, text = "刷屏$i", uid = 1L) }
        val peaks = ReplayPeakBookmarkExtractor.extract(spam, durationMillis = 20_000L)

        assertTrue(peaks.isEmpty())
    }

    @Test
    fun `peak centroid uses the two highest weighted votes from each known viewer`() {
        val items = listOf(
            chat(1_000L, text = "早到", uid = 1L),
            chat(2_000L, text = "开始了吗", uid = 1L),
            chat(3_000L, text = "等一下", uid = 1L),
            paidSuperChat(30_000L, price = 100, uid = 1L),
            paidSuperChat(30_000L, price = 50, uid = 1L),
            chat(30_000L, text = "跟上了", uid = 2L),
        )
        val peak = ReplayPeakBookmarkExtractor.extract(items, durationMillis = 40_000L, windowMillis = 40_000L).single()

        assertEquals(28_000L, peak.positionMillis)
        assertEquals(6, peak.burstCount)
    }

    @Test
    fun `majority-anonymous window keeps full weight instead of capping known viewers`() {
        val early = List(5) { i -> chat(10_000L, text = "匿名发言$i", uid = 0L).copy(user = "***") } +
            List(4) { chat(10_000L, text = "卧槽", uid = 10L) }
        val later = burstAt(30_000L, 8, text = "哈哈哈")
        val peaks = ReplayPeakBookmarkExtractor.extract(early + later, durationMillis = 60_000L, maxPeaks = 1)

        // 早峰 10.4 分高于晚峰 8 分；若错误截顶，早峰只剩 7.7 分。
        assertEquals(8_000L, peaks.single().positionMillis)
        assertEquals(9, peaks.single().burstCount)
    }

    @Test
    fun `multi-peak extraction respects maxPeaks minGapMillis and sorts ascending`() {
        // 4 个候选峰：15s(10条)、25s(8条，与15s仅隔10s应被合并)、45s(18条)、72s(14条)
        val items = buildList {
            addAll(burstAt(45_000L, 18)) // 故意乱序输入，验证按时间升序输出
            addAll(burstAt(15_000L, 10))
            addAll(burstAt(25_000L, 8))  // 距 15s 仅 10s < 15s，且弱于 15s，应被抑制
            addAll(burstAt(72_000L, 14))
        }
        val peaks = ReplayPeakBookmarkExtractor.extract(
            danmakuItems = items,
            durationMillis = 90_000L,
            maxPeaks = 3,
            minGapMillis = 15_000L,
        )
        assertEquals(3, peaks.size)
        assertEquals(listOf(13_000L, 43_000L, 70_000L), peaks.map { it.positionMillis })
        assertEquals(listOf(10, 18, 14), peaks.map { it.burstCount })
        assertEquals("高能峰值 #1 · 10条", peaks[0].label)
        assertEquals("高能峰值 #2 · 18条", peaks[1].label)
        assertEquals("高能峰值 #3 · 14条", peaks[2].label)
    }

    @Test
    fun `reaction lead and end boundary strictly clamp within 0 to durationMillis minus 1000`() {
        // 场景一：峰值在片头 1_000L，前置 2 秒不得为负，应钳制在 0L。
        val earlyPeak = ReplayPeakBookmarkExtractor.extract(
            danmakuItems = burstAt(1_000L, 8),
            durationMillis = 30_000L,
        ).single()
        assertEquals(0L, earlyPeak.positionMillis)

        // 场景二：postSeconds == 0 触发点紧贴片尾（fallbackTriggerOffsetMillis == durationMillis）。
        val tailFallback = ReplayPeakBookmarkExtractor.extract(
            danmakuItems = emptyList(),
            durationMillis = 60_000L,
            fallbackTriggerOffsetMillis = 60_000L,
        ).single()
        assertTrue(
            "片尾触发书签必须严格 <= durationMillis - 1000：${tailFallback.positionMillis}",
            tailFallback.positionMillis <= 59_000L,
        )
        assertEquals(58_000L, tailFallback.positionMillis)
        assertEquals("高能峰值", tailFallback.label)

        // 场景三：fallback 超出片尾时，钳制到精确的 durationMillis - 1000。
        val overshootFallback = ReplayPeakBookmarkExtractor.extract(
            danmakuItems = emptyList(),
            durationMillis = 60_000L,
            fallbackTriggerOffsetMillis = 65_000L,
        ).single()
        assertEquals(59_000L, overshootFallback.positionMillis)

        // 场景四：极短片段（durationMillis = 800L < 1000L），钳制到 0L 且严格 < durationMillis。
        val tinyClip = ReplayPeakBookmarkExtractor.extract(
            danmakuItems = emptyList(),
            durationMillis = 800L,
            fallbackTriggerOffsetMillis = 800L,
        ).single()
        assertEquals(0L, tinyClip.positionMillis)
        assertTrue(tinyClip.positionMillis < 800L)
    }

    @Test
    fun `empty or sparse danmaku falls back to trigger offset or returns empty when absent`() {
        // 空弹幕且无 fallback -> 空列表
        assertTrue(
            ReplayPeakBookmarkExtractor.extract(
                danmakuItems = emptyList(),
                durationMillis = 60_000L,
                fallbackTriggerOffsetMillis = null,
            ).isEmpty(),
        )

        // 仅 2 条零星普通弹幕（不足 4 条阈值）-> 走 fallback 并记录附近弹幕条数
        val sparse = listOf(chat(29_000L, uid = 1L), chat(30_000L, uid = 2L))
        val fallback = ReplayPeakBookmarkExtractor.extract(
            danmakuItems = sparse,
            durationMillis = 60_000L,
            fallbackTriggerOffsetMillis = 30_000L,
        )
        assertEquals(1, fallback.size)
        assertEquals(28_000L, fallback[0].positionMillis)
        assertEquals(2, fallback[0].burstCount)
        assertEquals("高能峰值 · 2条", fallback[0].label)
    }

    @Test
    fun `free gift banners are excluded while high-value super chats contribute to peak detection`() {
        // 15 秒处刷了 40 条免费银瓜子礼物 + 10 条杂项系统通知；40 秒处有 2 条 100 元 SC + 1 条聊天（加权 7.0 >= 4.0）。
        val items = buildList {
            repeat(40) { i -> add(freeSilverGift(15_000L + i * 20L, uid = (i + 1).toLong())) }
            repeat(10) { i ->
                add(DanmakuItem(16_000L + i * 20L, "系统公告", "sys", 0L, DanmakuKind.OTHER))
            }
            add(paidSuperChat(40_000L, price = 100, uid = 201L))
            add(paidSuperChat(40_000L, price = 100, uid = 202L))
            add(chat(40_000L, text = "好活", uid = 203L))
        }
        val peaks = ReplayPeakBookmarkExtractor.extract(
            danmakuItems = items,
            durationMillis = 60_000L,
            sessionPlatform = PlatformId.BILIBILI,
        )
        assertEquals("免费礼物刷屏不得生成峰值，仅高价值 SC 峰被提取", 1, peaks.size)
        assertEquals(38_000L, peaks[0].positionMillis)
        assertEquals(3, peaks[0].burstCount)
    }
}
