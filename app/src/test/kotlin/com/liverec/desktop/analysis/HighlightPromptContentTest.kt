package com.liverec.desktop.analysis

import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.translate.SubtitleBridge
import org.junit.Assert.assertTrue
import org.junit.Test

class HighlightPromptContentTest {

    @Test
    fun `buildTimelineDigest extracts top danmaku words and super chats into digest`() {
        val cues = listOf(
            SubtitleBridge.Cue(startMillis = 0L, endMillis = 30_000L, source = "今天给大家演示一下", translation = ""),
            SubtitleBridge.Cue(startMillis = 65_000L, endMillis = 95_000L, source = "哎呀我怎么空大了", translation = ""),
        )

        val items = listOf(
            // Minute 0
            DanmakuItem(atMillis = 10_000L, text = "来了来了", user = "u1", uid = 1),
            DanmakuItem(atMillis = 15_000L, text = "来了来了", user = "u2", uid = 2),
            // Minute 1
            DanmakuItem(atMillis = 70_000L, text = "哈哈哈哈哈", user = "u3", uid = 3),
            DanmakuItem(atMillis = 72_000L, text = "哈哈哈哈哈", user = "u4", uid = 4),
            DanmakuItem(atMillis = 75_000L, text = "空大笑死", user = "u5", uid = 5),
            DanmakuItem(atMillis = 80_000L, text = "老板大气", user = "u6", uid = 6, kind = DanmakuKind.SUPER_CHAT, price = 50),
        )

        val digest = buildTimelineDigest(
            subtitles = cues,
            danmakuTimes = items.map { it.atMillis },
            totalMillis = 120_000L,
            danmakuItems = items,
        )

        assertTrue("Digest should contain minute 0", digest.contains("[00:00]"))
        assertTrue("Digest should contain minute 1", digest.contains("[01:00]"))
        assertTrue("Minute 1 should contain hot danmaku", digest.contains("哈哈哈哈哈"))
        assertTrue("Minute 1 should contain SC", digest.contains("SC"))
        assertTrue("Minute 1 should contain subtitle text", digest.contains("空大"))
    }

    @Test
    fun `buildPrompt includes template instructions`() {
        val promptFunny = buildPrompt(
            roomTitle = "测试直播",
            digest = "[00:00] 弹幕 10 条 | 测试",
            hasSubtitles = true,
            totalMillis = 60_000L,
            template = HighlightTemplate.FUNNY,
        )
        assertTrue(promptFunny.contains("翻车"))
        assertTrue(promptFunny.contains("破防"))

        val promptClutch = buildPrompt(
            roomTitle = "测试竞技",
            digest = "[00:00] 弹幕 10 条 | 测试",
            hasSubtitles = true,
            totalMillis = 60_000L,
            template = HighlightTemplate.CLUTCH,
        )
        assertTrue(promptClutch.contains("极限操作"))
        assertTrue(promptClutch.contains("反杀"))
    }
}
