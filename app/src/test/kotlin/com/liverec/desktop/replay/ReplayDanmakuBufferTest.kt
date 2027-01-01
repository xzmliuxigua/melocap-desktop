package com.liverec.desktop.replay

import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.GiftMeta
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.platform.PlatformId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ReplayDanmakuBufferTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `slice keeps inclusive chat and gift boundaries and rebases them in time order`() {
        val buffer = ReplayDanmakuBuffer(10_000)
        val gift = item(2_000, "gift", DanmakuKind.GIFT)
        val chat = item(1_000, "chat")
        listOf(item(999, "before"), gift, chat, item(2_001, "after")).forEach(buffer::append)
        assertEquals(listOf(chat.copy(atMillis = 0), gift.copy(atMillis = 1_000)), buffer.snapshotSlice(1_000, 2_000))
        assertTrue(buffer.snapshotSlice(2_000, 1_000).isEmpty())
        assertEquals(4, buffer.bufferedCount())
    }

    @Test
    fun `super chat crossing either edge is clipped to the requested slice`() {
        val buffer = ReplayDanmakuBuffer(10_000)
        val left = item(100, "left", DanmakuKind.SUPER_CHAT, 1_600)
        val right = item(2_800, "right", DanmakuKind.SUPER_CHAT, 1_000)
        val spanning = item(50, "spanning", DanmakuKind.SUPER_CHAT, 4_000)
        listOf(left, right, spanning, item(0, "expired", DanmakuKind.SUPER_CHAT, 999)).forEach(buffer::append)
        assertEquals(
            listOf(
                spanning.copy(atMillis = 0, holdMillis = 2_000),
                left.copy(atMillis = 0, holdMillis = 700),
                right.copy(atMillis = 1_800, holdMillis = 200),
            ),
            buffer.snapshotSlice(1_000, 3_000),
        )
    }

    @Test
    fun `super chat clipped at slice end keeps only the remaining 120ms`() {
        val buffer = ReplayDanmakuBuffer(10_000L)
        buffer.append(item(100L, "near end", DanmakuKind.SUPER_CHAT, 1_000L))

        val clipped = buffer.snapshotSlice(0L, 220L).single()

        assertEquals(120L, clipped.holdMillis)
        assertTrue(clipped.atMillis + clipped.holdMillis <= 220L)
    }

    @Test
    fun `super chat without explicit duration uses the existing playback hold time`() {
        val buffer = ReplayDanmakuBuffer(10_000)
        buffer.append(item(0, "default hold", DanmakuKind.SUPER_CHAT))
        val sc = buffer.snapshotSlice(1_000, 2_000).single()
        assertEquals(0L, sc.atMillis)
        assertEquals(1_000L, sc.holdMillis)
    }

    @Test
    fun `eviction uses super chat end time and removes late stale items even behind a live super chat`() {
        val buffer = ReplayDanmakuBuffer(30_000)
        buffer.append(item(0, "still active", DanmakuKind.SUPER_CHAT, 26_000))
        buffer.append(item(1_000, "old chat"))
        buffer.append(item(25_000, "latest"))
        buffer.updateWindow(1_000)
        buffer.append(item(2_000, "late old chat"))
        assertEquals(2, buffer.bufferedCount())
        assertEquals(listOf("still active", "latest"), buffer.snapshotSlice(24_000, 25_000).map { it.text })
        buffer.clear()
        buffer.append(item(0, "fresh timeline"))
        assertEquals(listOf("fresh timeline"), buffer.snapshotSlice(0, 1_000).map { it.text })
    }

    @Test
    fun `item safety limit drops oldest arrivals even if timestamps do not advance`() {
        val buffer = ReplayDanmakuBuffer(10_000)
        buffer.append(item(0, "first"))
        val others = item(1, "others")
        repeat(120_000) { buffer.append(others) }
        assertEquals(120_000, buffer.bufferedCount())
        assertTrue(buffer.snapshotSlice(0, 0).isEmpty())
    }

    @Test
    fun `ASS export emits rebased dialogue and clipped super chat cards but skips empty ranges`() {
        val buffer = ReplayDanmakuBuffer(10_000)
        val output = File(temp.root, "replay.ass")
        assertFalse(buffer.exportAss(1_000, 4_000, output, style = DanmakuStyleConfig()))
        assertFalse(output.exists())
        buffer.append(item(100, "outside"))
        buffer.append(item(1_500, "replay chat"))
        buffer.append(item(500, "highlight message", DanmakuKind.SUPER_CHAT, 2_000))
        assertTrue(buffer.exportAss(1_000, 4_000, output, style = DanmakuStyleConfig()))
        val ass = output.readText()
        assertTrue(ass.contains("[Events]"))
        assertTrue(ass.lineSequence().any { it.startsWith("Dialogue: 0,0:00:00.50,") && it.endsWith("replay chat") })
        assertTrue(ass.lineSequence().any {
            it.startsWith("Dialogue: 2,0:00:00.00,0:00:01.50,SuperChatText,") && it.endsWith("highlight message")
        })
        assertFalse(ass.contains("outside"))
    }

    @Test
    fun `ASS export includes structured Bilibili gift banners alongside super chat by default`() {
        val buffer = ReplayDanmakuBuffer(10_000)
        buffer.append(item(1_200, "replay chat"))
        buffer.append(item(1_000, "highlight message", DanmakuKind.SUPER_CHAT, 3_000))
        buffer.append(item(1_500, "小花", DanmakuKind.GIFT).copy(
            gift = GiftMeta(sourcePlatform = "bilibili", giftName = "小花", count = 2,
                coinType = "gold", totalCoin = 100),
        ))
        val output = File(temp.root, "gift-replay.ass")

        assertTrue(buffer.exportAss(1_000, 4_000, output, style = DanmakuStyleConfig()))

        val dialogues = output.readLines().filter { it.startsWith("Dialogue: ") }
        assertTrue(dialogues.any { it.contains(",Danmaku,") && it.endsWith("replay chat") })
        assertTrue(dialogues.any { it.contains(",SuperChatText,") && it.endsWith("highlight message") })
        assertTrue(dialogues.any {
            it.startsWith("Dialogue: 4,0:00:00.50,") &&
                it.contains(",GiftBannerText,") && it.endsWith("小花 ×2")
        })
        assertTrue(dialogues.any { it.contains(",GiftBannerText,") && it.endsWith("¥0.1") })
        assertFalse(dialogues.any { it.contains(",Danmaku,") && it.contains("小花") })
    }

    @Test
    fun `ASS export uses Bilibili session platform for legacy free and unknown price gift banners`() {
        val buffer = ReplayDanmakuBuffer(10_000, sessionPlatform = PlatformId.BILIBILI)
        buffer.append(item(1_250, "旧醒目留言", DanmakuKind.SUPER_CHAT, 1_000))
        buffer.append(item(1_500, "辣条 ×2", DanmakuKind.GIFT))
        buffer.append(item(2_000, "旧礼物", DanmakuKind.GIFT).copy(price = DanmakuItem.PRICE_UNKNOWN))
        val output = File(temp.root, "legacy-gift-replay.ass")

        assertTrue(buffer.exportAss(1_000, 4_000, output, style = DanmakuStyleConfig()))

        val dialogues = output.readLines().filter { it.startsWith("Dialogue: ") }
        assertTrue(dialogues.any {
            it.startsWith("Dialogue: 2,0:00:00.25,") &&
                it.contains(",SuperChatText,") && it.endsWith("旧醒目留言")
        })
        assertTrue(dialogues.any {
            it.startsWith("Dialogue: 4,0:00:00.50,") &&
                it.contains(",GiftBannerText,") && it.endsWith("辣条 ×2")
        })
        assertTrue(dialogues.any {
            it.startsWith("Dialogue: 4,0:00:01.00,") &&
                it.contains(",GiftBannerText,") && it.endsWith("旧礼物 ×1")
        })
        assertFalse(dialogues.any { it.contains(",Danmaku,") })
    }

    @Test
    fun `ASS export skips a gift-only range when banners are disabled`() {
        val buffer = ReplayDanmakuBuffer(
            10_000,
            sessionPlatform = PlatformId.BILIBILI,
            includeGiftBanners = false,
        )
        buffer.append(item(1_500, "hidden legacy gift", DanmakuKind.GIFT))
        buffer.append(item(2_000, "hidden structured gift", DanmakuKind.GIFT).copy(
            gift = GiftMeta(sourcePlatform = "bilibili"),
        ))
        val output = File(temp.root, "hidden-gift-replay.ass")

        assertFalse(buffer.exportAss(1_000, 4_000, output))
        assertFalse(output.exists())
    }

    @Test
    fun `pinned danmaku capture retains pre-roll items and spanning super chat across eviction and captures post-roll`() {
        val buffer = ReplayDanmakuBuffer(windowMillis = 5_000L)
        buffer.append(item(1_000L, "too old"))
        buffer.append(item(2_000L, "spanning sc", DanmakuKind.SUPER_CHAT, hold = 6_000L))
        buffer.append(item(4_000L, "pre chat"))
        buffer.append(item(6_000L, "trigger chat"))

        val capture = buffer.beginPinnedCapture(preStartOutTs = 3_500L)

        // 持续推进远超滑窗长度，主缓冲中的激增前弹幕会被淘汰，但 Pin 捕获必须完整保住。
        buffer.append(item(10_000L, "post 1"))
        buffer.append(item(15_000L, "post 2"))
        buffer.append(item(20_000L, "post 3"))
        buffer.append(item(25_000L, "after slice end"))

        val plainSlice = buffer.snapshotSlice(3_500L, 22_000L)
        assertTrue("主缓冲应已淘汰 4s 处的旧弹幕", plainSlice.none { it.text == "pre chat" })

        val pinned = buffer.finishPinnedCapture(capture, sliceStartOutTs = 3_500L, sliceEndOutTs = 22_000L)
        assertEquals(
            listOf("spanning sc", "pre chat", "trigger chat", "post 1", "post 2", "post 3"),
            pinned.map { it.text },
        )
        val sc = pinned.first()
        assertEquals(0L, sc.atMillis)
        assertEquals(4_500L, sc.holdMillis)
        assertEquals(500L, pinned[1].atMillis)
        assertEquals(2_500L, pinned[2].atMillis)
        assertEquals(6_500L, pinned[3].atMillis)
        assertEquals(11_500L, pinned[4].atMillis)
        assertEquals(16_500L, pinned[5].atMillis)

        // 同一句柄二次 finish 应安全返回空列表。
        assertTrue(buffer.finishPinnedCapture(capture, 3_500L, 22_000L).isEmpty())
    }

    @Test
    fun `pinned danmaku capture clips super chat crossing end edge and supports idempotent cancel`() {
        val buffer = ReplayDanmakuBuffer(windowMillis = 10_000L)
        val keep = buffer.beginPinnedCapture(preStartOutTs = 1_000L)
        val cancelled = buffer.beginPinnedCapture(preStartOutTs = 1_000L)

        buffer.append(item(1_500L, "chat"))
        buffer.append(item(3_000L, "tail sc", DanmakuKind.SUPER_CHAT, hold = 5_000L))

        buffer.cancelPinnedCapture(cancelled)
        buffer.cancelPinnedCapture(cancelled)
        assertTrue(buffer.finishPinnedCapture(cancelled, 1_000L, 4_000L).isEmpty())

        val result = buffer.finishPinnedCapture(keep, sliceStartOutTs = 1_000L, sliceEndOutTs = 4_000L)
        assertEquals(2, result.size)
        assertEquals(500L, result[0].atMillis)
        assertEquals(2_000L, result[1].atMillis)
        assertEquals(1_000L, result[1].holdMillis)
    }

    @Test
    fun `pinned danmaku capture evicts oldest pre-roll items at capacity to preserve climax and post-roll`() {
        val buffer = ReplayDanmakuBuffer(windowMillis = 300_000L)
        buffer.append(item(1_000L, "oldest-pre-roll"))
        val preFiller = item(2_000L, "pre-filler")
        repeat(49_999) { buffer.append(preFiller) }

        val capture = buffer.beginPinnedCapture(preStartOutTs = 0L)

        // 触发高潮与续录段共写入 80_000 条（总计 130_000 > 120_000 上限），应淘汰最旧 10_000 条前置弹幕，
        // 完整保留最新高潮与后置弹幕。
        buffer.append(item(10_000L, "climax-start"))
        val postFiller = item(15_000L, "post-filler")
        repeat(79_998) { buffer.append(postFiller) }
        buffer.append(item(20_000L, "latest-post-roll"))

        val result = buffer.finishPinnedCapture(capture, sliceStartOutTs = 0L, sliceEndOutTs = 25_000L)
        assertEquals(120_000, result.size)
        assertFalse("超上限时应淘汰最旧的前置弹幕", result.any { it.text == "oldest-pre-roll" })
        assertEquals(40_000, result.count { it.text == "pre-filler" })
        assertTrue("高潮起点弹幕必须保留", result.any { it.text == "climax-start" })
        assertEquals(79_998, result.count { it.text == "post-filler" })
        assertEquals("latest-post-roll", result.last().text)
        assertEquals(20_000L, result.last().atMillis)
    }

    private fun item(ts: Long, text: String, kind: DanmakuKind = DanmakuKind.CHAT, hold: Long = 0) =
        DanmakuItem(atMillis = ts, text = text, user = "tester", uid = 1, kind = kind, holdMillis = hold)
}
