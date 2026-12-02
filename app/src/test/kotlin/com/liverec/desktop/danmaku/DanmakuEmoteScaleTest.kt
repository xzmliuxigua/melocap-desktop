package com.liverec.desktop.danmaku

import com.liverec.desktop.ui.player.danmakuVisibleBottomY
import com.liverec.desktop.ui.player.isDanmakuLaneVisible
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuEmoteScaleTest {

    private fun item(
        text: String,
        atMillis: Long,
        emotes: Map<String, EmoteSpec> = emptyMap(),
    ) = DanmakuItem(atMillis = atMillis, text = text, user = "tester", uid = 1L, emotes = emotes)

    @Test
    fun `行内表情按倍率放大并保持宽高比且占单轨`() {
        val textSizePx = 33f // 1080p 弹幕字号
        val url = "https://i0.hdslb.com/bfs/live/inline.png"
        val aspect = 1.6f
        val track = DanmakuTrack.build(
            source = listOf(
                item("前[大笑]后", 1_000L, mapOf("[大笑]" to EmoteSpec(url, "[大笑]"))),
            ),
            laneCount = 18,
            viewWidthPx = 1920f,
            textSizePx = textSizePx,
            measure = { it.length * textSizePx },
            emoteAspects = mapOf(url to aspect),
        )

        assertEquals(3, track.segmentCountAt(0))
        val emote = track.segmentAt(0, 1) as Segment.Emote
        assertFalse(emote.isStandalone)

        val expectedHeight = textSizePx * DanmakuTrack.INLINE_EMOTE_HEIGHT_SCALE
        val expectedWidth = expectedHeight * aspect
        assertTrue("行内表情应放大到 1.35x~1.5x 字高，实际=${emote.height / textSizePx}", emote.height / textSizePx in 1.35f..1.5f)
        assertEquals(expectedHeight, emote.height, 0.01f)
        assertEquals(expectedWidth, emote.width, 0.01f)
        assertEquals(aspect, emote.width / emote.height, 0.001f)
        assertEquals(1, track.laneSpanAt(0))

        // 验证紧跟在表情后面的文字起点严格等于 前文宽 + 表情宽
        val seg0 = track.segmentAt(0, 0) as Segment.Text
        assertEquals(seg0.width + emote.width, track.segmentXAt(0, 2, 0f), 0.01f)
    }

    @Test
    fun `整条房间大表情与单发括号表情与折叠计数表情均走独立放大并占双轨`() {
        val textSizePx = 33f
        val roomUrl = "https://i0.hdslb.com/bfs/live/room_big.png"
        val singleBracketUrl = "https://i0.hdslb.com/bfs/live/single.png"
        val collapsedUrl = "https://i0.hdslb.com/bfs/live/collapsed.png"
        val items = listOf(
            item("害怕", 1_000L, mapOf("害怕" to EmoteSpec(roomUrl, "害怕"))),
            item("[点赞]", 5_000L, mapOf("[点赞]" to EmoteSpec(singleBracketUrl, "[点赞]"))),
            item("害怕 (x4)", 9_000L, mapOf("害怕" to EmoteSpec(collapsedUrl, "害怕"))),
            item("[点赞] (x3)", 13_000L, mapOf("[点赞]" to EmoteSpec(collapsedUrl, "[点赞]"))),
        )
        val track = DanmakuTrack.build(
            source = items,
            laneCount = 18,
            viewWidthPx = 1920f,
            textSizePx = textSizePx,
            measure = { it.length * textSizePx * 0.55f },
            emoteAspects = mapOf(
                roomUrl to 1.25f,
                singleBracketUrl to 1.0f,
                collapsedUrl to 2.0f,
            ),
        )

        val expectedHeight = textSizePx * DanmakuTrack.STANDALONE_EMOTE_HEIGHT_SCALE
        assertTrue(
            "独立大表情应放大到 2.0x~2.45x 字高，实际=${expectedHeight / textSizePx}",
            expectedHeight / textSizePx in 2.0f..2.45f,
        )

        // 0: 整条房间大表情
        val roomSeg = track.segmentAt(0, 0) as Segment.Emote
        assertTrue(roomSeg.isStandalone)
        assertEquals(expectedHeight, roomSeg.height, 0.01f)
        assertEquals(expectedHeight * 1.25f, roomSeg.width, 0.01f)
        assertEquals(2, track.laneSpanAt(0))

        // 1: 单发括号表情也应作为独立大表情呈现
        val singleSeg = track.segmentAt(1, 0) as Segment.Emote
        assertTrue(singleSeg.isStandalone)
        assertEquals(expectedHeight, singleSeg.height, 0.01f)
        assertEquals(2, track.laneSpanAt(1))

        // 2 & 3: (xN) 折叠计数大表情，后缀紧贴大表情右缘
        for (idx in 2..3) {
            assertEquals(2, track.segmentCountAt(idx))
            val emoteSeg = track.segmentAt(idx, 0) as Segment.Emote
            val suffixSeg = track.segmentAt(idx, 1) as Segment.Text
            assertTrue(emoteSeg.isStandalone)
            assertEquals(expectedHeight, emoteSeg.height, 0.01f)
            assertEquals(expectedHeight * 2.0f, emoteSeg.width, 0.01f)
            assertEquals(2, track.laneSpanAt(idx))
            assertEquals(emoteSeg.width, track.segmentXAt(idx, 1, 0f), 0.01f)
            assertTrue(suffixSeg.text.startsWith(" (x"))
        }
        assertEquals(4, track.emoteStats.wholeCount)
    }

    @Test
    fun `超宽图与窄画幅与单轨场景按比例约束不占满半屏也不裁切`() {
        // 1. 超宽横幅大表情在竖屏画幅（360px 宽）下不得超过画幅比例上限，且保持宽高比
        val wideAspect = 6.0f
        val constrained = DanmakuTrack.computeEmoteSize(
            aspect = wideAspect,
            textSizePx = 30f,
            isStandalone = true,
            viewWidthPx = 360f,
            laneCount = 10,
        )
        assertNotNull(constrained)
        val maxAllowed = 360f * DanmakuTrack.STANDALONE_EMOTE_MAX_VIEW_WIDTH_RATIO
        assertTrue("宽度不应超过窄屏占比上限：$constrained", constrained!!.width <= maxAllowed + 0.01f)
        assertTrue("宽度必须远小于半屏", constrained.width < 180f)
        assertEquals(wideAspect, constrained.width / constrained.height, 0.001f)

        // 2. 只有 1 条可用轨道时，独立大表情自动缩进单轨高度内，不向画布外溢出
        val laneHeight = 20f * DanmakuLayout.LANE_SPACING
        val singleLaneSize = DanmakuTrack.computeEmoteSize(
            aspect = 1.5f,
            textSizePx = 20f,
            isStandalone = true,
            viewWidthPx = 1280f,
            laneCount = 1,
            laneHeightPx = laneHeight,
        )
        assertNotNull(singleLaneSize)
        assertTrue("单轨场景高度不应超过单轨高：${singleLaneSize!!.height} vs $laneHeight", singleLaneSize.height <= laneHeight + 0.01f)
        assertEquals(1.5f, singleLaneSize.width / singleLaneSize.height, 0.001f)
        assertEquals(1, DanmakuTrack.laneSpanFor(singleLaneSize.height, laneHeight, laneCount = 1))
    }

    @Test
    fun `多轨大表情占用连续轨道防相邻行重叠且不在末轨越界`() {
        val textSizePx = 33f
        val laneHeight = textSizePx * DanmakuLayout.LANE_SPACING
        val bigUrl = "https://i0.hdslb.com/bfs/live/big.png"

        // 同一时刻依次排入：普通文字 -> 大表情(占2轨) -> 普通文字
        val track = DanmakuTrack.build(
            source = listOf(
                item("第0轨普通弹幕", 1_000L),
                item("大表情", 1_000L, mapOf("大表情" to EmoteSpec(bigUrl, "大表情"))),
                item("普通跟排弹幕", 1_000L),
            ),
            laneCount = 4,
            viewWidthPx = 1920f,
            textSizePx = textSizePx,
            measure = { it.length * textSizePx },
            emoteAspects = mapOf(bigUrl to 1.0f),
            laneHeightPx = laneHeight,
        )

        assertEquals(0, track.laneAt(0))
        assertEquals(1, track.laneSpanAt(0))

        // 大表情需占 2 条连续空轨，lane 0 被占所以它落在 lane 1（占 1 和 2）
        assertEquals(1, track.laneAt(1))
        assertEquals(2, track.laneSpanAt(1))

        // 下一条普通弹幕绝不能插到 lane 2（会和大表情下半身重叠），必须推到 lane 3
        assertEquals(3, track.laneAt(2))
        assertEquals(1, track.laneSpanAt(2))

        // 若只剩最后 1 条空轨（共 3 轨：第 0 轨和第 1 轨均被占，仅剩第 2 轨），占 2 轨的大表情必须拒绝排入第 2 轨防底边越界
        val tightTrack = DanmakuTrack.build(
            source = listOf(
                item("占0轨", 1_000L),
                item("占1轨", 1_000L),
                item("不能越界的大表情", 1_000L, mapOf("不能越界的大表情" to EmoteSpec(bigUrl, "不能越界的大表情"))),
            ),
            laneCount = 3,
            viewWidthPx = 1920f,
            textSizePx = textSizePx,
            measure = { it.length * textSizePx },
            emoteAspects = mapOf(bigUrl to 1.0f),
            laneHeightPx = laneHeight,
        )
        assertEquals(0, tightTrack.laneAt(0))
        assertEquals(1, tightTrack.laneAt(1))
        assertEquals(DanmakuTrack.NO_LANE, tightTrack.laneAt(2))
        assertEquals(1, tightTrack.dropped)
    }

    @Test
    fun `预览可见轨道判断与垂直居中偏移在边界处不截切`() {
        val laneHeight = 48f
        val topInset = 60f
        val maxBottom = danmakuVisibleBottomY(
            heightPx = 720f,
            areaRatio = 0.5f,
            topInsetPx = topInset,
            laneHeight = laneHeight,
        )
        // maxBottom = 360 -> 60 + 6*48 = 348 <= 360 -> 共 6 轨 (0..5)
        assertTrue(isDanmakuLaneVisible(lane = 4, topInsetPx = topInset, laneHeight = laneHeight, maxBottomY = maxBottom, laneSpan = 2))
        assertFalse(isDanmakuLaneVisible(lane = 5, topInsetPx = topInset, laneHeight = laneHeight, maxBottomY = maxBottom, laneSpan = 2))

        assertEquals(8f, DanmakuTrack.centeredOffsetInBand(96f, 80f), 0.001f)
        assertEquals(0f, DanmakuTrack.centeredOffsetInBand(40f, 50f), 0.001f)
    }
}
