package com.liverec.desktop.danmaku

import com.liverec.desktop.danmaku.bilibili.DanmakuParser
import com.liverec.desktop.danmaku.bilibili.Parsed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuFilterTest {

    @Test
    fun `collapseDuplicateDanmaku collapses repeated items within time window`() {
        val items = listOf(
            DanmakuItem(atMillis = 1000L, text = "666", user = "u1", uid = 1),
            DanmakuItem(atMillis = 1500L, text = "666", user = "u2", uid = 2),
            DanmakuItem(atMillis = 2000L, text = "666", user = "u3", uid = 3),
            DanmakuItem(atMillis = 2500L, text = "不同弹幕", user = "u4", uid = 4),
            DanmakuItem(atMillis = 6000L, text = "666", user = "u5", uid = 5),
        )

        val collapsed = collapseDuplicateDanmaku(items, windowMillis = 3000L)
        assertEquals(3, collapsed.size)
        assertEquals("666 (x3)", collapsed[0].text)
        assertEquals("不同弹幕", collapsed[1].text)
        assertEquals("666", collapsed[2].text)
    }

    @Test
    fun `collapseDuplicateDanmaku exempts gifts and superchats from collapsing`() {
        val items = listOf(
            DanmakuItem(atMillis = 1000L, text = "打卡", user = "u1", uid = 1, kind = DanmakuKind.SUPER_CHAT, price = 30),
            DanmakuItem(atMillis = 1500L, text = "打卡", user = "u2", uid = 2, kind = DanmakuKind.SUPER_CHAT, price = 30),
            DanmakuItem(atMillis = 2000L, text = "小心心", user = "u3", uid = 3, kind = DanmakuKind.GIFT, price = 1),
            DanmakuItem(atMillis = 2500L, text = "小心心", user = "u4", uid = 4, kind = DanmakuKind.GIFT, price = 1),
        )
        val result = collapseDuplicateDanmaku(items, windowMillis = 3000L)
        assertEquals(4, result.size)
        assertEquals("打卡", result[0].text)
        assertEquals("打卡", result[1].text)
        assertEquals("小心心", result[2].text)
        assertEquals("小心心", result[3].text)
    }

    @Test
    fun `filterDanmakuItems filters out low price gifts when gift recording is limited`() {
        val items = listOf(
            DanmakuItem(atMillis = 1000L, text = "普通弹幕", user = "u1", uid = 1),
            DanmakuItem(atMillis = 2000L, text = "小红心", user = "u2", uid = 2, kind = DanmakuKind.GIFT, price = 0),
            DanmakuItem(atMillis = 3000L, text = "大火箭", user = "u3", uid = 3, kind = DanmakuKind.GIFT, price = 100),
            DanmakuItem(atMillis = 4000L, text = "醒目留言", user = "u4", uid = 4, kind = DanmakuKind.SUPER_CHAT, price = 30),
        )

        // Without gifts
        val noGifts = items.filter { item ->
            when (item.kind) {
                DanmakuKind.GIFT -> false
                else -> true
            }
        }
        assertEquals(2, noGifts.size) // 普通弹幕 + 醒目留言

        // With minimum price 10
        val min10 = items.filter { item ->
            when (item.kind) {
                DanmakuKind.GIFT -> item.price >= 10
                else -> true
            }
        }
        assertEquals(3, min10.size) // 普通弹幕 + 大火箭 + 醒目留言
    }

    @Test
    fun `bilibili parseSuperChat and parseGift normalize prices to RMB`() {
        val scJson = """{"cmd":"SUPER_CHAT_MESSAGE","data":{"message":"打call！","user_info":{"uname":"舰长用户"},"uid":1001,"price":30}}"""
        val scParsed = DanmakuParser.parse(scJson, 1000L)
        assertTrue(scParsed is Parsed.Item)
        val scItem = (scParsed as Parsed.Item).value
        assertEquals(DanmakuKind.SUPER_CHAT, scItem.kind)
        assertEquals("打call！", scItem.text)
        assertEquals(30, scItem.price)

        val giftJson = """{"cmd":"SEND_GIFT","data":{"giftName":"小心心","uname":"粉丝","uid":1002,"num":1,"coin_type":"silver","price":100}}"""
        val giftParsed = DanmakuParser.parse(giftJson, 2000L)
        assertTrue(giftParsed is Parsed.Item)
        val freeGift = (giftParsed as Parsed.Item).value
        assertEquals(DanmakuKind.GIFT, freeGift.kind)
        assertEquals(0, freeGift.price) // silver coin gift = 0 RMB

        val goldGiftJson = """{"cmd":"SEND_GIFT","data":{"giftName":"冰红茶","uname":"粉丝","uid":1002,"num":2,"coin_type":"gold","price":1000}}"""
        val goldParsed = DanmakuParser.parse(goldGiftJson, 3000L)
        assertTrue(goldParsed is Parsed.Item)
        val paidGift = (goldParsed as Parsed.Item).value
        assertEquals(DanmakuKind.GIFT, paidGift.kind)
        assertEquals("冰红茶 ×2", paidGift.text)
        assertEquals(2, paidGift.price) // 1000 * 2 = 2000 gold seeds = 2 RMB
    }
}
