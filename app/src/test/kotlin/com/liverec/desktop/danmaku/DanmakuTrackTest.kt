package com.liverec.desktop.danmaku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 弹幕分段：一条弹幕可能是纯文字、纯表情，或者「文字 + 表情 + 文字」。
 * 播放器靠这一层把它切成若干段，文字段画字、表情段画图。
 */
class DanmakuTrackTest {

    private fun item(text: String, atMillis: Long, emotes: Map<String, EmoteSpec> = emptyMap()) =
        DanmakuItem(atMillis = atMillis, text = text, user = "tester", uid = 1L, emotes = emotes)

    private fun spec(url: String, descript: String = "") = EmoteSpec(url = url, descript = descript)

    private fun build(
        items: List<DanmakuItem>,
        aspects: Map<String, Float> = emptyMap(),
    ) = DanmakuTrack.build(
        source = items,
        laneCount = 10,
        viewWidthPx = 1920f,
        textSizePx = 40f,
        measure = { text -> text.length * 40f },
        emoteAspects = aspects,
    )

    @Test
    fun `没有表情的弹幕是一整段文字`() {
        val track = build(listOf(item("你好世界", 1000L)))

        assertEquals(1, track.size)
        assertEquals(1, track.segmentCountAt(0))
        assertTrue(track.segmentAt(0, 0) is Segment.Text)
        assertEquals("你好世界", (track.segmentAt(0, 0) as Segment.Text).text)
    }

    @Test
    fun `文字夹表情切成三段`() {
        val token = "[大笑]"
        val track = build(
            items = listOf(
                item("前${token}后", 1000L, mapOf(token to spec("http://x/a.png"))),
            ),
            aspects = mapOf("http://x/a.png" to 1.5f),
        )

        assertEquals(3, track.segmentCountAt(0))
        assertTrue(track.segmentAt(0, 0) is Segment.Text)
        assertEquals("前", (track.segmentAt(0, 0) as Segment.Text).text)

        val mid = track.segmentAt(0, 1)
        assertTrue("中间那段应该是表情图，实际是 $mid", mid is Segment.Emote)
        assertEquals("http://x/a.png", (mid as Segment.Emote).url)
        val expectedHeight = 40f * DanmakuTrack.INLINE_EMOTE_HEIGHT_SCALE
        assertEquals(expectedHeight, mid.height, 0.01f)
        assertEquals(expectedHeight * 1.5f, mid.width, 0.01f)

        assertEquals("后", (track.segmentAt(0, 2) as Segment.Text).text)
    }

    @Test
    fun `整条就是一张大表情时不拆文字`() {
        val token = "小胖子"
        val track = build(
            items = listOf(item(token, 1000L, mapOf(token to spec("http://x/big.png", descript = token)))),
            aspects = mapOf("http://x/big.png" to 1f),
        )

        assertEquals(1, track.segmentCountAt(0))
        assertTrue(track.segmentAt(0, 0) is Segment.Emote)
        assertEquals(1, track.emoteStats.wholeCount)
    }

    @Test
    fun `图没取到时退回文字 不会出现空白`() {
        val token = "[大笑]"
        val track = build(
            items = listOf(item("前${token}后", 1000L, mapOf(token to spec("http://x/missing.png")))),
            aspects = emptyMap(),
        )

        val joined = (0 until track.segmentCountAt(0))
            .map { track.segmentAt(0, it) }
            .filterIsInstance<Segment.Text>()
            .joinToString("") { it.text }
        assertTrue("应当退回文字而不是空白，实际是 $joined", joined.contains("[大笑]"))
        assertTrue(
            "不应该产生表情段",
            (0 until track.segmentCountAt(0)).none { track.segmentAt(0, it) is Segment.Emote },
        )
    }

    @Test
    fun `表情段的宽度计入整条宽度`() {
        val token = "[大笑]"
        val plain = build(listOf(item("xx", 1000L)))
        val withEmote = build(
            items = listOf(item("x${token}x", 1000L, mapOf(token to spec("http://x/a.png")))),
            aspects = mapOf("http://x/a.png" to 2f),
        )

        assertTrue(
            "表情宽度没计入：${withEmote.widthAt(0)} vs 纯文字 ${plain.widthAt(0)}",
            withEmote.widthAt(0) > plain.widthAt(0) + 70f,
        )
    }

    @Test
    fun `空文本弹幕被过滤掉`() {
        val track = build(listOf(item("", 1000L), item("有字", 2000L)))
        assertEquals(1, track.size)
        assertEquals("有字", track.textAt(0))
    }
}
