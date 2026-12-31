package com.liverec.desktop.danmaku
import com.liverec.desktop.danmaku.tierColorsFor
import com.liverec.desktop.danmaku.GOLD_TIER
import com.liverec.desktop.danmaku.ORANGE_TIER
import com.liverec.desktop.danmaku.RED_TIER
import com.liverec.desktop.danmaku.MAGENTA_TIER

import com.liverec.desktop.danmaku.bilibili.DanmakuParser
import com.liverec.desktop.danmaku.bilibili.Parsed
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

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
    fun testDanmakuStoreReadFlushesActiveOpenWriterAndReleasesHandle() {
        val sessionDir = tempFolder.newFolder("active_read_session")
        val store = DanmakuStore.open(sessionDir)
        try {
            repeat(25) { idx ->
                store.append(DanmakuItem(atMillis = idx * 100L, text = "实时弹幕-$idx", user = "U$idx", uid = idx.toLong()))
            }
            // 读取仍在录制中的会话时应自动 flush 活跃写入器，确保全部可见
            val liveRead = DanmakuStore.read(sessionDir)
            assertEquals(25, liveRead.size)
            assertEquals("实时弹幕-24", liveRead.last().text)
            assertTrue(DanmakuStore.hasDanmaku(sessionDir))
        } finally {
            assertNotNull(store.finish())
        }
        // 关闭后 Windows 文件句柄已完全释放，文件可被直接删除
        assertTrue(DanmakuStore.fileOf(sessionDir).delete())
    }

    @Test
    fun testDanmakuStoreImmediatelyFlushesHighValueEventsAndPeriodicallyFlushesQuietRoom() {
        val sessionDir = tempFolder.newFolder("danmaku_high_value_flush")
        val file = DanmakuStore.fileOf(sessionDir)
        val store = DanmakuStore.open(sessionDir)
        try {
            // 首条普通弹幕触发领先 flush
            store.append(DanmakuItem(atMillis = 100L, text = "首条普通弹幕", user = "U0", uid = 1L))
            // 紧接着的 SC / 礼物 / 上舰必须立即刷盘，不等 1s 周期
            store.append(DanmakuItem(atMillis = 200L, text = "重要SC", user = "U1", uid = 2L, kind = DanmakuKind.SUPER_CHAT, price = 50))
            store.append(DanmakuItem(atMillis = 300L, text = "重要礼物", user = "U2", uid = 3L, kind = DanmakuKind.GIFT, price = 10))
            store.append(DanmakuItem(atMillis = 400L, text = "新舰长", user = "U3", uid = 4L, kind = DanmakuKind.MEMBER))
            val immediateRaw = file.readText(Charsets.UTF_8)
            assertTrue(immediateRaw.contains("重要SC"))
            assertTrue(immediateRaw.contains("重要礼物"))
            assertTrue(immediateRaw.contains("新舰长"))

            // 紧接着的普通弹幕先缓冲，在房间转静默后由后台轻量定时 flush 自动落盘
            store.append(DanmakuItem(atMillis = 500L, text = "静默前尾弹幕", user = "U4", uid = 5L))
            val deadline = System.currentTimeMillis() + 3_500L
            while (System.currentTimeMillis() < deadline && !file.readText(Charsets.UTF_8).contains("静默前尾弹幕")) {
                Thread.sleep(100L)
            }
            assertTrue("静默房间缓冲弹幕应被后台定时 flush 刷出", file.readText(Charsets.UTF_8).contains("静默前尾弹幕"))
        } finally {
            store.finish()
        }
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

    @Test
    fun testSuperChatFaceFieldRoundTripAndLegacyCompat() {
        val sessionDir = tempFolder.newFolder("sc_face_session")
        val faceUrl = "https://i0.hdslb.com/bfs/face/member_sc_50.jpg"
        val store = DanmakuStore.open(sessionDir)
        store.append(
            DanmakuItem(
                atMillis = 2_000L,
                text = "网页版 SC 测试",
                user = "打赏老板",
                uid = 888L,
                kind = DanmakuKind.SUPER_CHAT,
                price = 50,
                holdMillis = 60_000L,
                userFaceUrl = faceUrl,
            ),
        )
        store.append(
            DanmakuItem(
                atMillis = 3_000L,
                text = "普通弹幕无头像",
                user = "路人",
                uid = 889L,
            ),
        )
        store.finish()

        val jsonlFile = DanmakuStore.fileOf(sessionDir)
        val rawLines = jsonlFile.readLines(Charsets.UTF_8)
        assertTrue("SC 行应写出 face 字段", rawLines[0].contains("\"face\":\"$faceUrl\""))
        assertTrue("无头像弹幕不应写出 face 字段", !rawLines[1].contains("\"face\""))

        // 追加老版本无 face、face=null 与空白 face 的历史行验证向后兼容
        jsonlFile.appendText(
            """{"t":4000,"x":"旧SC无face","u":"旧用户","i":1,"k":"sc","p":30}""" + "\n" +
                """{"t":5000,"x":"SC空face","u":"空用户","i":2,"k":"sc","p":50,"face":null}""" + "\n" +
                """{"t":6000,"x":"SC空白face","u":"空白用户","i":3,"k":"sc","p":50,"face":"   "}""" + "\n",
            Charsets.UTF_8,
        )

        val loaded = DanmakuStore.read(sessionDir)
        assertEquals(5, loaded.size)
        assertEquals(faceUrl, loaded[0].userFaceUrl)
        assertNull(loaded[1].userFaceUrl)
        assertNull(loaded[2].userFaceUrl)
        assertNull(loaded[3].userFaceUrl)
        assertNull(loaded[4].userFaceUrl)
    }

    @Test
    fun testBilibiliParserExtractsAndNormalizesSuperChatFace() {
        val httpJson = """
            {
              "cmd": "SUPER_CHAT_MESSAGE",
              "data": {
                "uid": 1001,
                "price": 50,
                "time": 60,
                "message": "50元网页版测试",
                "user_info": {
                  "uname": "舰长A",
                  "face": "http://i1.hdslb.com/bfs/face/avatar_http.jpg"
                }
              }
            }
        """.trimIndent()
        val protoRelativeJson = """
            {
              "cmd": "SUPER_CHAT_MESSAGE",
              "data": {
                "uid": 1002,
                "price": 100,
                "time": 120,
                "message": "100元协议相对",
                "user_info": {
                  "uname": "舰长B",
                  "face": "//i2.hdslb.com/bfs/face/avatar_proto.png"
                }
              }
            }
        """.trimIndent()
        val unsafeJson = """
            {
              "cmd": "SUPER_CHAT_MESSAGE",
              "data": {
                "uid": 1003,
                "price": 30,
                "time": 60,
                "message": "非法头像地址",
                "user_info": {
                  "uname": "用户C",
                  "face": "file:///tmp/evil.png"
                }
              }
            }
        """.trimIndent()

        val httpItem = (DanmakuParser.parse(httpJson, 1_000L) as Parsed.Item).value
        assertEquals("https://i1.hdslb.com/bfs/face/avatar_http.jpg", httpItem.userFaceUrl)
        assertEquals("舰长A", httpItem.user)
        assertEquals(50, httpItem.price)

        val protoItem = (DanmakuParser.parse(protoRelativeJson, 2_000L) as Parsed.Item).value
        assertEquals("https://i2.hdslb.com/bfs/face/avatar_proto.png", protoItem.userFaceUrl)

        val unsafeItem = (DanmakuParser.parse(unsafeJson, 3_000L) as Parsed.Item).value
        assertNull(unsafeItem.userFaceUrl)
    }

    @Test
    fun testSuperChatWebTiersBatteryFormattingAndAvatarCache() = runBlocking {
        // 6 档 B 站网页版配色精确校验（含 50 元真实采样色值）
        val t30 = SuperChatLogic.tierColorsFor(30)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFEDF5FF), t30.headerBg)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF2A60B2), t30.bodyBg)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF2A60B2), t30.borderColor)

        val t50 = SuperChatLogic.tierColorsFor(50)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFDBFFFD), t50.headerBg)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF427D9E), t50.bodyBg)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF427D9E), t50.borderColor)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF5F6867), t50.headerUserText)

        assertEquals(SuperChatLogic.GOLD_TIER, SuperChatLogic.tierColorsFor(100))
        assertEquals(SuperChatLogic.ORANGE_TIER, SuperChatLogic.tierColorsFor(500))
        assertEquals(SuperChatLogic.RED_TIER, SuperChatLogic.tierColorsFor(1000))
        assertEquals(SuperChatLogic.MAGENTA_TIER, SuperChatLogic.tierColorsFor(2000))
        assertEquals(androidx.compose.ui.graphics.Color(0xFFFFDBE5), SuperChatLogic.MAGENTA_TIER.headerBg)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFAB1A32), SuperChatLogic.MAGENTA_TIER.bodyBg)

        // 电池数换算与 <=0 兜底
        assertEquals("300电池", SuperChatLogic.formatBattery(-1))
        assertEquals("300电池", SuperChatLogic.formatBattery(0))
        assertEquals("300电池", SuperChatLogic.formatBattery(30))
        assertEquals("500电池", SuperChatLogic.formatBattery(50))
        assertEquals("1000电池", SuperChatLogic.formatBattery(100))
        assertEquals("5000电池", SuperChatLogic.formatBattery(500))
        assertEquals("10000电池", SuperChatLogic.formatBattery(1000))
        assertEquals("20000电池", SuperChatLogic.formatBattery(2000))

        // 头像 URL 规范化与 Compose/Skia 独立缓存
        val dir = tempFolder.newFolder("sc_avatar_cache_test")
        val avatarUrl = "https://i0.hdslb.com/bfs/face/cache_test_avatar.png"
        val pngBytes = org.jetbrains.skia.Surface.makeRaster(
            org.jetbrains.skia.ImageInfo(16, 16, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.PREMUL),
        ).use { s ->
            s.canvas.clear(0xFF33AAEE.toInt())
            s.makeImageSnapshot().use { it.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes }
        }
        File(dir, EmoteImages.cacheName(avatarUrl)).writeBytes(pngBytes)

        val scList = listOf(
            DanmakuItem(0L, "带头像", "U1", 1L, DanmakuKind.SUPER_CHAT, price = 50, userFaceUrl = "//i0.hdslb.com/bfs/face/cache_test_avatar.png"),
            DanmakuItem(0L, "非法链", "U2", 2L, DanmakuKind.SUPER_CHAT, price = 50, userFaceUrl = "https://evil.com/x.png"),
        )
        val urls = EmoteImages.avatarUrlsOf(scList)
        assertEquals(listOf(avatarUrl), urls)

        val loadedCompose = EmoteImages.preloadProgressiveAvatars(urls, cacheDir = dir) {}
        assertEquals(16, loadedCompose.getValue(avatarUrl).width)
        assertSame(loadedCompose.getValue(avatarUrl), EmoteImages.cachedAvatarBitmap("http://i0.hdslb.com/bfs/face/cache_test_avatar.png"))

        EmoteImages.preloadSkiaAvatars(urls, cacheDir = dir).use { skiaLoaded ->
            assertEquals(16, skiaLoaded.images.getValue(avatarUrl).width)
        }
    }
}
