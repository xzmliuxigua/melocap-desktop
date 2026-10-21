package com.liverec.desktop.danmaku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DanmakuStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun testDanmakuJsonlWriteAndReadRoundTrip() {
        val sessionDir = tempFolder.newFolder("test_session")
        val store = DanmakuStore.open(sessionDir)

        val item1 = DanmakuItem(
            atMillis = 1500L,
            text = "主播晚上好！",
            user = "观众小李",
            uid = 10001L,
            kind = DanmakuKind.CHAT,
            medalName = "粉丝团",
            medalLevel = 10,
        )

        val item2 = DanmakuItem(
            atMillis = 3200L,
            text = "赠送了 1 个西瓜",
            user = "土豪榜一",
            uid = 10002L,
            kind = DanmakuKind.GIFT,
            price = 100,
        )

        val item3 = DanmakuItem(
            atMillis = 5000L,
            text = "[妙啊] 精彩操作",
            user = "弹幕老哥",
            uid = 10003L,
            kind = DanmakuKind.CHAT,
            emotes = mapOf("[妙啊]" to EmoteSpec(url = "https://example.com/miaoa.png", descript = "妙啊")),
        )

        store.append(item1)
        store.append(item2)
        store.append(item3)

        assertEquals(3L, store.count)
        assertEquals(1L, store.emoteCount)

        val finishedFile = store.finish()
        assertNotNull(finishedFile)
        assertTrue(finishedFile!!.exists())
        assertTrue(finishedFile.length() > 0)

        // 读取回内存校验
        val loadedItems = DanmakuStore.read(sessionDir)
        assertEquals(3, loadedItems.size)

        assertEquals("主播晚上好！", loadedItems[0].text)
        assertEquals(1500L, loadedItems[0].atMillis)
        assertEquals("粉丝团", loadedItems[0].medalName)
        assertEquals(10, loadedItems[0].medalLevel)

        assertEquals("赠送了 1 个西瓜", loadedItems[1].text)
        assertEquals(DanmakuKind.GIFT, loadedItems[1].kind)
        assertEquals(100, loadedItems[1].price)

        assertEquals("[妙啊] 精彩操作", loadedItems[2].text)
        assertTrue(loadedItems[2].emotes.containsKey("[妙啊]"))
        assertEquals("https://example.com/miaoa.png", loadedItems[2].emotes["[妙啊]"]?.url)
    }

    @Test
    fun testDanmakuExportToAss() {
        val items = listOf(
            DanmakuItem(atMillis = 1000L, text = "第一条普通弹幕", user = "用户A", uid = 1L),
            DanmakuItem(atMillis = 2000L, text = "第二条舰长高亮", user = "用户B", uid = 2L, kind = DanmakuKind.MEMBER),
            DanmakuItem(atMillis = 3000L, text = "醒目留言 SC 内容", user = "用户C", uid = 3L, kind = DanmakuKind.SUPER_CHAT),
        )

        val ass = DanmakuExport.toAss(
            items = items,
            width = 1920,
            height = 1080,
            title = "测试直播间录屏",
        )

        assertTrue("ASS must contain Script Info", ass.contains("[Script Info]"))
        assertTrue("ASS must contain PlayResX 1920", ass.contains("PlayResX: 1920"))
        assertTrue("ASS must contain PlayResY 1080", ass.contains("PlayResY: 1080"))
        assertTrue("ASS must contain Styles definition", ass.contains("[V4+ Styles]"))
        assertTrue("ASS must contain Events section", ass.contains("[Events]"))
        assertTrue("ASS must format move command", ass.contains("\\move("))
        assertTrue("ASS must contain danmaku text", ass.contains("第一条普通弹幕"))
        assertTrue("ASS must contain SC text", ass.contains("醒目留言 SC 内容"))
    }

    @Test
    fun testDanmakuExportToXml() {
        val items = listOf(
            DanmakuItem(atMillis = 2500L, text = "666666", user = "用户A", uid = 12345L),
        )

        val xml = DanmakuExport.toXml(items, startedAtMillis = 1700000000000L)
        assertTrue(xml.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"))
        assertTrue(xml.contains("<chatserver>chat.bilibili.com</chatserver>"))
        assertTrue(xml.contains("666666</d>"))
        assertTrue(xml.contains("12345,0\">"))
    }
}
