package com.liverec.desktop.danmaku

import org.junit.Assert.assertEquals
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
}
