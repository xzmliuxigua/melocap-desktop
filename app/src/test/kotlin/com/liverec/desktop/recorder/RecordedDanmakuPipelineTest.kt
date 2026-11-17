package com.liverec.desktop.recorder

import com.liverec.desktop.danmaku.*
import com.liverec.desktop.danmaku.bilibili.DanmakuParser
import com.liverec.desktop.danmaku.bilibili.Parsed
import com.liverec.desktop.data.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import javax.xml.parsers.DocumentBuilderFactory

class RecordedDanmakuPipelineTest {
    @get:Rule val temp = TemporaryFolder()
    private val items = listOf(
        """{"cmd":"DANMU_MSG","info":[[],"测试普通弹幕",[123,"观众"]]}""",
        """{"cmd":"SEND_GIFT","data":{"giftName":"免费礼物","uname":"观众","uid":123,"num":1,"coin_type":"silver","price":100}}""",
        """{"cmd":"SEND_GIFT","data":{"giftName":"付费礼物","uname":"观众","uid":123,"num":2,"coin_type":"gold","price":1000}}""",
        """{"cmd":"SUPER_CHAT_MESSAGE","data":{"message":"测试SC<&>","user_info":{"uname":"观众"},"uid":123,"price":30}}""",
    ).mapIndexed { i, json -> (DanmakuParser.parse(json, (i + 1) * 1000L) as Parsed.Item).value }

    private fun client(after: suspend () -> Unit = {}) = object : DanmakuClient {
        override val id = com.liverec.desktop.platform.PlatformId.BILIBILI
        override suspend fun run(roomId: String, onItem: (DanmakuItem) -> Unit) {
            assertEquals("local-room", roomId)
            items.forEach(onItem)
            after()
        }
    }

    @Test fun `global and room gift SC switches control actual JSONL writes`() = runBlocking {
        for (gift in listOf(false, true)) for (sc in listOf(false, true)) {
            for (roomGift in listOf(INHERIT_SWITCH, SWITCH_OFF, SWITCH_ON)) {
                for (roomSc in listOf(INHERIT_SWITCH, SWITCH_OFF, SWITCH_ON)) {
                    val dir = temp.newFolder()
                    collectRecordedDanmaku(client(), "local-room", dir,
                        RoomOverrides(recordDanmakuGift = roomGift, recordDanmakuSuperChat = roomSc), gift, sc, 2)
                    val saved = DanmakuStore.read(dir)
                    val expected = mutableListOf("测试普通弹幕")
                    if (roomGift == SWITCH_ON || (roomGift == INHERIT_SWITCH && gift)) expected += "付费礼物 ×2"
                    if (roomSc == SWITCH_ON || (roomSc == INHERIT_SWITCH && sc)) expected += "测试SC<&>"
                    assertEquals("global=$gift/$sc room=$roomGift/$roomSc", expected, saved.map { it.text })
                }
            }
        }
    }

    @Test fun `gift threshold includes boundary zero retains free gifts and export preserves timing`() = runBlocking {
        for ((threshold, prices) in listOf(0 to listOf(0, 2), 1 to listOf(2), 2 to listOf(2), 3 to emptyList<Int>())) {
            val dir = temp.newFolder()
            collectRecordedDanmaku(client(), "local-room", dir, RoomOverrides(), true, true, threshold)
            val saved = DanmakuStore.read(dir)
            assertEquals(prices, saved.filter { it.kind == DanmakuKind.GIFT }.map { it.price })
            assertEquals(1000L, saved.first().atMillis)
            assertEquals(30, saved.last().price)
            val ass = DanmakuExport.toAss(saved, 1920, 1080)
            assertTrue(ass.contains("测试普通弹幕"))
            assertTrue(ass.contains("测试SC<&>"))
            assertTrue(ass.contains("0:00:01.00"))
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(DanmakuExport.toXml(saved, 0L).byteInputStream())
            val nodes = doc.getElementsByTagName("d")
            assertEquals(saved.size, nodes.length)
            assertEquals("测试SC<&>", nodes.item(nodes.length - 1).textContent)
        }
    }

    @Test fun `client failure finalizes accepted events and allows reopening`() = runBlocking {
        val dir = temp.newFolder()
        collectRecordedDanmaku(client { throw IOException("simulated disconnect") }, "local-room", dir, RoomOverrides(), true, true, 0)
        assertEquals(4, DanmakuStore.read(dir).size)
        val reopened = DanmakuStore.open(dir)
        reopened.append(items.first().copy(atMillis = 5000L))
        assertNotNull(reopened.finish())
        assertEquals(5, DanmakuStore.read(dir).size)
    }

    @Test fun `cancellation propagates and closes store without dropping accepted events`() = runBlocking {
        val dir = temp.newFolder()
        val entered = CompletableDeferred<Unit>()
        val job = launch {
            collectRecordedDanmaku(client { entered.complete(Unit); awaitCancellation() }, "local-room", dir, RoomOverrides(), true, true, 0)
        }
        entered.await()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertEquals(4, DanmakuStore.read(dir).size)
        assertTrue(DanmakuStore.fileOf(dir).delete())
    }

    @Test fun `empty stream creates no readable events`() = runBlocking {
        val dir = temp.newFolder()
        val empty = object : DanmakuClient {
        override val id = com.liverec.desktop.platform.PlatformId.BILIBILI
            override suspend fun run(roomId: String, onItem: (DanmakuItem) -> Unit) = Unit
        }
        collectRecordedDanmaku(empty, "local-room", dir, RoomOverrides(), false, false, 1)
        assertFalse(DanmakuStore.hasDanmaku(dir))
        assertTrue(DanmakuStore.read(dir).isEmpty())
    }
}
