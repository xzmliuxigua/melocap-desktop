package com.liverec.desktop.ui

import com.liverec.desktop.data.*
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.ui.screens.StreamerBadge
import com.liverec.desktop.ui.screens.streamerBadgesOf
import org.junit.Assert.*
import org.junit.Test

class StreamerBadgesTest {

    private fun sampleStreamer(
        autoRecord: Boolean = true,
        segmentMinutes: Int = SEGMENT_INHERIT,
        recordDanmaku: Int = DANMAKU_INHERIT,
        recordDanmakuGift: Int = INHERIT_SWITCH,
        recordDanmakuSuperChat: Int = INHERIT_SWITCH,
        autoSubtitle: Int = INHERIT_SWITCH,
        autoConvertToMp4: Int = INHERIT_SWITCH,
        keepForever: Boolean = false,
    ) = Streamer(
        id = "streamer-1",
        platform = PlatformId.BILIBILI,
        roomInput = "12345",
        roomId = "12345",
        displayName = "测试主播",
        autoRecord = autoRecord,
        segmentMinutes = segmentMinutes,
        recordDanmaku = recordDanmaku,
        recordDanmakuGift = recordDanmakuGift,
        recordDanmakuSuperChat = recordDanmakuSuperChat,
        autoSubtitle = autoSubtitle,
        autoConvertToMp4 = autoConvertToMp4,
        keepForever = keepForever,
    )

    @Test
    fun `default streamer produces baseline badges`() {
        val badges = streamerBadgesOf(sampleStreamer())
        val texts = badges.map { it.text }
        assertEquals(listOf("自动录制", "分段:默认", "弹幕:默认"), texts)
        assertFalse(badges.any { it.isProtected })
    }

    @Test
    fun `keepForever adds protected teal badge`() {
        val badges = streamerBadgesOf(sampleStreamer(keepForever = true))
        val first = badges.first()
        assertEquals("永久保留", first.text)
        assertTrue(first.isProtected)
        assertTrue(first.active)
    }

    @Test
    fun `non-autoRecord produces alert-only badge`() {
        val badges = streamerBadgesOf(sampleStreamer(autoRecord = false))
        assertTrue(badges.any { it.text == "仅检测提醒" && !it.active })
    }

    @Test
    fun `custom segmentMinutes formats properly`() {
        val badges = streamerBadgesOf(sampleStreamer(segmentMinutes = 60))
        assertTrue(badges.any { it.text == "60m分段" })
    }

    @Test
    fun `danmaku switches format properly`() {
        val onBadges = streamerBadgesOf(sampleStreamer(recordDanmaku = DANMAKU_ON))
        assertTrue(onBadges.any { it.text == "弹幕:开" && it.active })

        val offBadges = streamerBadgesOf(sampleStreamer(recordDanmaku = DANMAKU_OFF))
        assertTrue(offBadges.any { it.text == "弹幕:关" && !it.active })
    }

    @Test
    fun `gift and superchat overrides reflected`() {
        val badges = streamerBadgesOf(
            sampleStreamer(
                recordDanmakuGift = SWITCH_OFF,
                recordDanmakuSuperChat = SWITCH_OFF,
            ),
        )
        val texts = badges.map { it.text }
        assertTrue(texts.contains("不录礼物"))
        assertTrue(texts.contains("不录SC"))
    }

    @Test
    fun `subtitle and convert overrides reflected`() {
        val badges = streamerBadgesOf(
            sampleStreamer(
                autoSubtitle = SWITCH_ON,
                autoConvertToMp4 = SWITCH_ON,
            ),
        )
        val texts = badges.map { it.text }
        assertTrue(texts.contains("生成字幕"))
        assertTrue(texts.contains("自动转MP4"))
    }
}
