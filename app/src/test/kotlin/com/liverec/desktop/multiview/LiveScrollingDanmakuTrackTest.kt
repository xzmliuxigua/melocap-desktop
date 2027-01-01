package com.liverec.desktop.multiview

import com.liverec.desktop.danmaku.DanmakuFilter
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.EmoteSpec
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.platform.PlatformId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveScrollingDanmakuTrackTest {

    private fun chatEvent(seqId: Long, atMillis: Long, text: String, user: String = "观众"): MultiViewLiveDanmakuEvent =
        MultiViewLiveDanmakuEvent(
            seqId = seqId,
            item = DanmakuItem(
                atMillis = atMillis,
                text = text,
                user = user,
                uid = 0L,
                kind = DanmakuKind.CHAT,
            ),
        )

    @Test
    fun `incremental track locks lanes so arriving danmaku never shifts flying items`() {
        val track = LiveScrollingDanmakuTrack()
        val measure: (String) -> Float = { it.length * 16f }

        val first = chatEvent(1L, 1_000L, "第一条弹幕")
        track.sync(
            events = listOf(first),
            nowMillis = 1_000L,
            viewWidthPx = 800f,
            laneCount = 4,
            textSizePx = 20f,
            laneHeightPx = 30f,
            travelMillis = 8_000L,
            emoteAspects = emptyMap(),
            sessionPlatform = PlatformId.BILIBILI,
            measure = measure,
        )
        val initialLane = track.activeItems(1_000L).single().lane
        assertEquals(0, initialLane)

        // 第二条与第三条陆续到来，且第一条已退出输入缓冲窗口时，仍在飞弹幕的轨道号必须保持不变
        val second = chatEvent(2L, 1_100L, "第二条弹幕")
        val third = chatEvent(3L, 1_200L, "第三条弹幕")
        track.sync(
            events = listOf(second, third),
            nowMillis = 1_250L,
            viewWidthPx = 800f,
            laneCount = 4,
            textSizePx = 20f,
            laneHeightPx = 30f,
            travelMillis = 8_000L,
            emoteAspects = emptyMap(),
            sessionPlatform = PlatformId.BILIBILI,
            measure = measure,
        )
        val bySeq = track.activeItems(1_250L).associateBy { it.seqId }
        assertEquals(initialLane, bySeq[1L]?.lane)
        assertEquals(1, bySeq[2L]?.lane)
        assertEquals(2, bySeq[3L]?.lane)
    }

    @Test
    fun `standalone emote spans multiple lanes and saturating lanes drops cleanly`() {
        val track = LiveScrollingDanmakuTrack()
        val measure: (String) -> Float = { it.length * 14f }
        val emoteUrl = "https://i0.hdslb.com/bfs/emote/test.png"
        val emoteEvent = MultiViewLiveDanmakuEvent(
            seqId = 10L,
            item = DanmakuItem(
                atMillis = 2_000L,
                text = "[赞]",
                user = "观众",
                uid = 0L,
                kind = DanmakuKind.CHAT,
                emotes = mapOf("[赞]" to EmoteSpec(url = emoteUrl, descript = "[赞]")),
            ),
        )
        track.sync(
            events = listOf(emoteEvent),
            nowMillis = 2_000L,
            viewWidthPx = 800f,
            laneCount = 2,
            textSizePx = 20f,
            laneHeightPx = 28f,
            travelMillis = 8_000L,
            emoteAspects = mapOf(emoteUrl to 1f),
            sessionPlatform = PlatformId.BILIBILI,
            measure = measure,
        )
        val activeEmote = track.activeItems(2_000L).single()
        assertEquals(0, activeEmote.lane)
        assertEquals(2, activeEmote.laneSpan)

        // 所有轨道已被该大表情占满，紧接着的新弹幕应安全丢弃而不重叠
        track.sync(
            events = listOf(emoteEvent, chatEvent(11L, 2_050L, "不该重叠")),
            nowMillis = 2_050L,
            viewWidthPx = 800f,
            laneCount = 2,
            textSizePx = 20f,
            laneHeightPx = 28f,
            travelMillis = 8_000L,
            emoteAspects = mapOf(emoteUrl to 1f),
            sessionPlatform = PlatformId.BILIBILI,
            measure = measure,
        )
        assertEquals(listOf(10L), track.activeItems(2_050L).map { it.seqId })
    }

    @Test
    fun `expiration and lane resize preserve surviving flying items`() {
        val track = LiveScrollingDanmakuTrack()
        val measure: (String) -> Float = { it.length * 16f }
        val e1 = chatEvent(1L, 0L, "快过期")
        val e2 = chatEvent(2L, 4_000L, "刚入场")

        track.sync(
            events = listOf(e1, e2),
            nowMillis = 4_000L,
            viewWidthPx = 800f,
            laneCount = 3,
            textSizePx = 20f,
            laneHeightPx = 30f,
            travelMillis = 5_000L,
            emoteAspects = emptyMap(),
            sessionPlatform = PlatformId.BILIBILI,
            measure = measure,
        )
        assertEquals(2, track.activeItems(4_000L).size)
        val e2LaneBeforeResize = track.activeItems(4_000L).first { it.seqId == 2L }.lane

        // 缩减轨道数且 e1 超时飞出
        track.sync(
            events = listOf(e1, e2),
            nowMillis = 5_500L,
            viewWidthPx = 800f,
            laneCount = 2,
            textSizePx = 20f,
            laneHeightPx = 30f,
            travelMillis = 5_000L,
            emoteAspects = emptyMap(),
            sessionPlatform = PlatformId.BILIBILI,
            measure = measure,
        )
        val surviving = track.activeItems(5_500L)
        assertEquals(listOf(2L), surviving.map { it.seqId })
        assertEquals(e2LaneBeforeResize, surviving.single().lane)

        assertTrue(track.hasActiveItems(5_500L))
        assertFalse(track.hasActiveItems(12_000L))
    }

    @Test
    fun `LiveStreamFilter applies static rules, duplicate collapse and per-second cap with SC exemption`() {
        val filter = DanmakuFilter.LiveStreamFilter(
            DanmakuFilterConfig(
                blockedKeywords = listOf("剧透"),
                collapseDuplicates = true,
                duplicateWindowMillis = 3_000L,
                maxPerSecond = 2,
            ),
        )

        assertFalse(filter.accept(DanmakuItem(1_000L, "这是剧透消息", "甲", 1L, DanmakuKind.CHAT)))
        assertTrue(filter.accept(DanmakuItem(1_000L, "666", "甲", 1L, DanmakuKind.CHAT)))
        // 重复弹幕在窗口内被折叠抑制
        assertFalse(filter.accept(DanmakuItem(1_200L, "666", "乙", 2L, DanmakuKind.CHAT)))
        // 第二条不同消息在 1s 上限内放行
        assertTrue(filter.accept(DanmakuItem(1_300L, "牛啊", "丙", 3L, DanmakuKind.CHAT)))
        // 第三条普通消息触发每秒 2 条限流
        assertFalse(filter.accept(DanmakuItem(1_400L, "太强了", "丁", 4L, DanmakuKind.CHAT)))
        // SC 醒目留言豁免去重与限流
        assertTrue(filter.accept(DanmakuItem(1_450L, "主播加油", "金主", 5L, DanmakuKind.SUPER_CHAT, price = 30)))
        // 下一秒窗口恢复
        assertTrue(filter.accept(DanmakuItem(2_100L, "新的一秒", "戊", 6L, DanmakuKind.CHAT)))
        // 重复窗口过后允许再次显示相同文案
        assertTrue(filter.accept(DanmakuItem(4_500L, "666", "己", 7L, DanmakuKind.CHAT)))
    }

    @Test
    fun `viewport rescale recomputes widthPx and travelMillis without shifting locked lane`() {
        val track = LiveScrollingDanmakuTrack()
        val ev = chatEvent(1L, 1_000L, "缩放测试")
        track.sync(
            events = listOf(ev),
            nowMillis = 1_000L,
            viewWidthPx = 320f,
            laneCount = 3,
            textSizePx = 11f,
            laneHeightPx = 16f,
            travelMillis = 8_000L,
            emoteAspects = emptyMap(),
            sessionPlatform = PlatformId.BILIBILI,
            measure = { it.length * 11f },
        )
        val before = track.activeItems(1_000L).single()
        assertEquals(0, before.lane)
        assertEquals(44f, before.widthPx, 0.01f)

        // 模拟聚焦放大至 1920x1080 大屏
        track.sync(
            events = listOf(ev),
            nowMillis = 1_500L,
            viewWidthPx = 1920f,
            laneCount = 6,
            textSizePx = 34f,
            laneHeightPx = 50f,
            travelMillis = 10_000L,
            emoteAspects = emptyMap(),
            sessionPlatform = PlatformId.BILIBILI,
            measure = { it.length * 34f },
        )
        val after = track.activeItems(1_500L).single()
        assertEquals(before.lane, after.lane)
        assertEquals(136f, after.widthPx, 0.01f)
        assertEquals(10_000L, after.travelMillis)
    }

    @Test
    fun `LiveStreamFilter rate-limited message does not poison duplicate window`() {
        val filter = DanmakuFilter.LiveStreamFilter(
            DanmakuFilterConfig(
                collapseDuplicates = true,
                duplicateWindowMillis = 3_000L,
                maxPerSecond = 1,
            ),
        )
        assertTrue(filter.accept(DanmakuItem(1_000L, "第一条", "甲", 1L, DanmakuKind.CHAT)))
        // 超频被丢弃的第二条不应写入去重窗口
        assertFalse(filter.accept(DanmakuItem(1_100L, "被限流", "乙", 2L, DanmakuKind.CHAT)))
        // 下一秒再次发送相同文案应正常放行
        assertTrue(filter.accept(DanmakuItem(2_050L, "被限流", "丙", 3L, DanmakuKind.CHAT)))
    }
}
