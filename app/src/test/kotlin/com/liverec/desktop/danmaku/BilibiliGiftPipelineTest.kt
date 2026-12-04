package com.liverec.desktop.danmaku

import com.liverec.desktop.danmaku.bilibili.BilibiliGiftCatalogCache
import com.liverec.desktop.danmaku.bilibili.BilibiliGiftTracker
import com.liverec.desktop.danmaku.bilibili.DanmakuParser
import com.liverec.desktop.danmaku.bilibili.Parsed
import com.liverec.desktop.danmaku.bilibili.normalizeBilibiliGiftIconUrl
import com.liverec.desktop.danmaku.bilibili.parseGiftConfigJson
import com.liverec.desktop.data.SWITCH_OFF
import com.liverec.desktop.data.SWITCH_ON
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.RoomOverrides
import com.liverec.desktop.recorder.collectRecordedDanmaku
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class BilibiliGiftPipelineTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `金额辅助函数保留亚元精度并兼容旧整数元及未知价`() {
        val fractional = item(gift = GiftMeta(totalCoin = 100, coinType = "GoLd"))
        assertEquals(100L, fractional.effectivePriceCoin())
        assertEquals(0.1, fractional.effectivePriceYuan(), 0.000001)
        val fractionalMeta = requireNotNull(fractional.gift)
        assertEquals(0.1, fractionalMeta.priceYuan, 0.000001)
        assertTrue(fractionalMeta.isPaidGold)
        assertTrue(GiftMeta(totalCoin = 100).isPaidGold)
        assertFalse(GiftMeta().isPaidGold)
        val silver = item(gift = GiftMeta(totalCoin = 9000, coinType = "SILVER"))
        assertEquals(0L, silver.effectivePriceCoin())
        assertEquals(0.0, silver.giftMeta().priceYuan, 0.0)
        assertFalse(silver.giftMeta().isPaidGold)
        assertEquals(2500L, item(price = 99, gift = GiftMeta(totalCoin = 2500)).effectivePriceCoin())
        assertEquals(3000L, item(price = 3, gift = GiftMeta()).effectivePriceCoin())
        assertEquals(0L, item(price = DanmakuItem.PRICE_UNKNOWN).effectivePriceCoin())
        assertEquals(2_147_483_647_000L, item(price = Int.MAX_VALUE).effectivePriceCoin())
    }

    @Test
    fun `横幅与滚动分类优先使用结构化平台而不是会话猜测`() {
        val cases = listOf(
            Triple(item(gift = GiftMeta(sourcePlatform = "BiLiBiLi")), null, true),
            Triple(item(price = 10, gift = GiftMeta(sourcePlatform = "douyu")), PlatformId.BILIBILI, false),
            Triple(item(kind = DanmakuKind.MEMBER), null, true),
            Triple(item(price = 1), null, true),
            Triple(item(), PlatformId.BILIBILI, true),
            Triple(item(price = -1), PlatformId.DOUYU, false),
            Triple(item(), PlatformId.KUAISHOU, false),
            Triple(item(kind = DanmakuKind.CHAT), PlatformId.BILIBILI, false),
            Triple(item(kind = DanmakuKind.SUPER_CHAT, price = 30), PlatformId.BILIBILI, false),
        )
        for ((event, platform, expected) in cases) {
            assertEquals(expected, event.isGiftBannerEvent(platform))
            assertEquals(event.kind != DanmakuKind.SUPER_CHAT && !expected, event.isScrollingDanmaku(platform))
        }
        assertNull(item().giftIconUrl())
        assertNull(item(gift = GiftMeta(iconUrl = "  ")).giftIconUrl())
        assertEquals(ICON, item(gift = GiftMeta(iconUrl = ICON)).giftIconUrl())
    }

    @Test
    fun `SEND_GIFT 优先总价并保留完整身份数量及时间轴`() {
        val data = sendData().put("num", 2).put("price", 1000).put("total_coin", 3500)
            .put("batch_combo_id", "combo-a")
        val event = parseItem("SEND_GIFT", data)
        assertEquals(1234L, event.atMillis)
        assertEquals("观众", event.user)
        assertEquals(42L, event.uid)
        assertEquals("小花 ×2", event.text)
        assertEquals(DanmakuKind.GIFT, event.kind)
        assertEquals(3, event.price)
        assertEquals(
            GiftMeta(sourcePlatform = "bilibili", giftId = 7, giftName = "小花", count = 2,
                coinType = "gold", totalCoin = 3500, comboId = "combo-a"),
            event.gift,
        )
    }

    @Test
    fun `SEND_GIFT 无总价时以单价乘数量且数量至少一件`() {
        for (total in listOf(0, -1)) {
            val event = parseItem("SEND_GIFT", sendData().put("num", 3).put("total_coin", total))
            assertEquals(3000, event.giftMeta().totalCoin)
            assertEquals(3, event.price)
        }
        for (num in listOf(0, -2)) {
            val event = parseItem("SEND_GIFT", sendData().put("num", num).put("total_coin", 0))
            assertEquals(1, event.giftMeta().count)
            assertEquals("小花", event.text)
            assertEquals(1000, event.giftMeta().totalCoin)
        }
        val large = parseItem("SEND_GIFT", sendData().put("num", Int.MAX_VALUE)
            .put("price", Int.MAX_VALUE).put("total_coin", 0))
        assertEquals(Int.MAX_VALUE, large.giftMeta().totalCoin)
    }

    @Test
    fun `SEND_GIFT 亚元不丢精度银瓜子不算付费空连击标识为 null`() {
        val fractional = parseItem("SEND_GIFT", sendData().put("price", 100).put("total_coin", 100)
            .put("batch_combo_id", " "))
        assertEquals(0, fractional.price)
        assertEquals(100L, fractional.effectivePriceCoin())
        assertNull(fractional.giftMeta().comboId)
        val silver = parseItem("SEND_GIFT", sendData().put("coin_type", "silver").put("total_coin", 5000))
        assertEquals("silver", silver.giftMeta().coinType)
        assertEquals(5000, silver.giftMeta().totalCoin)
        assertEquals(0, silver.price)
        assertEquals(0L, silver.effectivePriceCoin())
    }

    @Test
    fun `盲盒保留开出的礼物原盒名称和价格但不重复计价`() {
        val blind = JSONObject().put("original_gift_name", "惊喜盲盒").put("original_gift_price", 5000)
        val multiple = parseItem("SEND_GIFT", sendData().put("num", 2).put("total_coin", 200)
            .put("blind_gift", blind))
        assertEquals("小花 ×2（惊喜盲盒）", multiple.text)
        assertEquals("惊喜盲盒", multiple.giftMeta().blindBoxName)
        assertEquals(5000, multiple.giftMeta().blindBoxPriceCoin)
        assertEquals(200L, multiple.effectivePriceCoin())
        assertEquals("小花（惊喜盲盒）", parseItem("SEND_GIFT", sendData().put("blind_gift", blind)).text)
        assertEquals("小花", parseItem("SEND_GIFT", sendData().put("blind_gift", JSONObject.NULL)).text)
        val unnamed = parseItem("SEND_GIFT", sendData().put("blind_gift",
            JSONObject().put("original_gift_name", " ")))
        assertNull(unnamed.giftMeta().blindBoxName)
        assertEquals("小花", unnamed.text)
    }

    @Test
    fun `内嵌图标优先目录缺失或非法时回查并再次校验目录地址`() {
        val embedded = parseItem("SEND_GIFT", sendData().put("gift_info",
            JSONObject().put("img_basic", "http://i0.hdslb.com/bfs/live/gift.png")),
            resolver = { error("合法内嵌图标不应查目录") })
        assertEquals(ICON, embedded.giftIconUrl())
        for (raw in listOf("", "https://example.com/gift.png", "https://hdslb.com.evil.test/a.png")) {
            val fallback = parseItem("SEND_GIFT", sendData().put("gift_info", JSONObject().put("img_basic", raw)),
                resolver = { id -> assertEquals(7, id); "//i0.hdslb.com/bfs/live/catalog.webp" })
            assertEquals("https://i0.hdslb.com/bfs/live/catalog.webp", fallback.giftIconUrl())
        }
        assertNull(parseItem("SEND_GIFT", sendData(), resolver = { "https://evil.test/gift.png" }).giftIconUrl())
        assertNull(parseItem("SEND_GIFT", sendData()).giftIconUrl())
    }

    @Test
    fun `COMBO_SEND 已被多条 SEND_GIFT 覆盖时忽略不再重复入库`() {
        val tracker = BilibiliGiftTracker()
        parseItem("SEND_GIFT", sendData().put("batch_combo_id", "batch"), tracker = tracker)
        parseItem("SEND_GIFT", sendData().put("batch_combo_id", "batch").put("num", 2)
            .put("total_coin", 2000), tracker = tracker)
        assertTrue(parsePacket("COMBO_SEND", comboData(3, 3000), tracker) is Parsed.Ignored)
        assertTrue(parsePacket("COMBO_SEND", comboData(2, 2000), tracker) is Parsed.Ignored)
    }

    @Test
    fun `COMBO_SEND 只补齐数量和金额增量且总价回退不会产生负数或二次补款`() {
        val tracker = BilibiliGiftTracker()
        parseItem("SEND_GIFT", sendData().put("batch_combo_id", "batch").put("num", 2)
            .put("total_coin", 2000), tracker = tracker)
        val delta = parseItem("COMBO_SEND", comboData(5, 7500), tracker = tracker, resolver = { ICON })
        assertEquals("小花 ×3", delta.text)
        assertEquals(3, delta.giftMeta().count)
        assertEquals(5500, delta.giftMeta().totalCoin)
        assertEquals(5, delta.price)
        assertEquals("batch", delta.giftMeta().comboId)
        assertEquals(ICON, delta.giftIconUrl())
        assertTrue(parsePacket("COMBO_SEND", comboData(5, 7500), tracker) is Parsed.Ignored)
        val lower = parseItem("COMBO_SEND", comboData(6, 7000), tracker = tracker)
        assertEquals(1, lower.giftMeta().count)
        assertEquals(0, lower.giftMeta().totalCoin)
        val recovered = parseItem("COMBO_SEND", comboData(7, 8000), tracker = tracker)
        assertEquals(500, recovered.giftMeta().totalCoin)
    }

    @Test
    fun `独立 COMBO_SEND 全量记录缺省币种推断 gold 银瓜子仍免费`() {
        val tracker = BilibiliGiftTracker()
        val full = parseItem("COMBO_SEND", comboData(4, 4200), tracker = tracker)
        assertEquals(42L, full.uid)
        assertEquals("观众", full.user)
        assertEquals(4, full.giftMeta().count)
        assertEquals(4200, full.giftMeta().totalCoin)
        assertEquals("gold", full.giftMeta().coinType)
        assertEquals(4, full.price)
        val silver = parseItem("COMBO_SEND", comboData(2, 2000).put("coin_type", "silver")
            .put("batch_combo_id", "silver-batch"), tracker = tracker)
        assertEquals(2000, silver.giftMeta().totalCoin)
        assertEquals(0, silver.price)
        val unkeyed = comboData(2, 2000).put("batch_combo_id", "")
        assertEquals(2, parseItem("COMBO_SEND", unkeyed, tracker = tracker).giftMeta().count)
        assertEquals(2, parseItem("COMBO_SEND", unkeyed, tracker = tracker).giftMeta().count)
        // 旧两参数调用没有状态机，仍能独立解析。
        assertTrue(DanmakuParser.parse(packet("COMBO_SEND", comboData(2, 2000)), 1L) is Parsed.Item)
    }

    @Test
    fun `连击状态有界过期且不同连接不共享计费状态`() {
        var now = 0L
        val tracker = BilibiliGiftTracker(maxEntries = 2, comboTtlMillis = 1000L, clockMillis = { now })
        tracker.recordSendGift("a", 1, 1000)
        tracker.recordSendGift("b", 1, 1000)
        tracker.recordSendGift("c", 1, 1000)
        assertNull(tracker.acceptComboSend("b", 1, 1000))
        assertEquals(1, tracker.acceptComboSend("a", 1, 1000)!!.deltaCount)
        now = 1000L
        assertEquals(1, tracker.acceptComboSend("a", 1, 1000)!!.deltaCount)
        val freshConnection = BilibiliGiftTracker()
        assertEquals(1, freshConnection.acceptComboSend("a", 1, 1000)!!.deltaCount)
    }

    @Test
    fun `GUARD_BUY 保留总金瓜子而非再次乘购买数量`() {
        val event = parseItem("GUARD_BUY", guardData().put("num", 2), resolver = { id ->
            assertEquals(10001, id)
            ICON
        })
        assertEquals(DanmakuKind.MEMBER, event.kind)
        assertEquals("舰长 ×2", event.text)
        assertEquals(198, event.price)
        assertEquals(3, event.medalLevel)
        assertEquals(GiftMeta(sourcePlatform = "bilibili", giftId = 10001, giftName = "舰长", count = 2,
            coinType = "gold", totalCoin = 198000, guardLevel = 3, iconUrl = ICON), event.gift)
    }

    @Test
    fun `USER_TOAST_MSG 兼容角色名兜底及购买单位`() {
        for ((level, name) in listOf(1 to "总督", 2 to "提督", 3 to "舰长")) {
            val event = parseItem("USER_TOAST_MSG", toastData().put("guard_level", level)
                .put("role_name", JSONObject.NULL).put("num", 2))
            assertEquals("$name ×2月", event.text)
            assertEquals(name, event.giftMeta().giftName)
            assertEquals(level, event.giftMeta().guardLevel)
            assertEquals(198000, event.giftMeta().totalCoin)
            assertEquals(DanmakuKind.MEMBER, event.kind)
        }
        val named = parseItem("USER_TOAST_MSG", toastData().put("role_name", "续费舰长"))
        assertEquals("续费舰长", named.text)
        assertEquals("gold", named.giftMeta().coinType)
        assertEquals(1, parseItem("GUARD_BUY", guardData().put("num", 0)).giftMeta().count)
    }

    @Test
    fun `上舰双通知双向短窗去重且重复包不延长八秒窗口`() {
        for (firstIsBuy in listOf(true, false)) {
            var now = 0L
            val tracker = BilibiliGiftTracker(clockMillis = { now })
            val firstCmd = if (firstIsBuy) "GUARD_BUY" else "USER_TOAST_MSG"
            val otherCmd = if (firstIsBuy) "USER_TOAST_MSG" else "GUARD_BUY"
            val firstData = if (firstIsBuy) guardData() else toastData()
            val otherData = if (firstIsBuy) toastData() else guardData()
            parseItem(firstCmd, firstData, tracker = tracker)
            now = 7999L
            assertTrue(parsePacket(otherCmd, otherData, tracker) is Parsed.Ignored)
            assertTrue(parsePacket(firstCmd, firstData, tracker) is Parsed.Ignored)
            now = 8000L
            parseItem(otherCmd, otherData, tracker = tracker)
        }
    }

    @Test
    fun `上舰不同用户等级正常保留未知用户不错误互相去重`() {
        val tracker = BilibiliGiftTracker(clockMillis = { 0L })
        parseItem("GUARD_BUY", guardData(), tracker = tracker)
        parseItem("USER_TOAST_MSG", toastData().put("uid", 43), tracker = tracker)
        parseItem("USER_TOAST_MSG", toastData().put("guard_level", 2), tracker = tracker)
        parseItem("USER_TOAST_MSG", toastData().put("uid", 0), tracker = tracker)
        parseItem("GUARD_BUY", guardData().put("uid", 0), tracker = tracker)
    }

    @Test
    fun `状态机显式时间参数及 guard 容量过期可离线验证`() {
        val tracker = BilibiliGiftTracker(maxEntries = 2, guardWindowMillis = 100L)
        assertTrue(tracker.acceptGuard(1L, 3, atMillis = 0L))
        assertTrue(tracker.acceptGuard(2L, 3, atMillis = 0L))
        assertFalse(tracker.acceptGuard(1L, 3, atMillis = 99L))
        assertTrue(tracker.acceptGuard(1L, 3, atMillis = 100L))
        assertTrue(tracker.acceptGuard(3L, 3, atMillis = 100L))
        assertTrue(tracker.acceptGuard(4L, 3, atMillis = 100L))
        assertTrue(tracker.acceptGuard(1L, 3, atMillis = 100L))
    }

    @Test
    fun `非法报文缺失礼物名和 protobuf 数据不会生成礼物`() {
        assertTrue(DanmakuParser.parse("not-json", 0L) is Parsed.Ignored)
        assertTrue(DanmakuParser.parse("""{"cmd":"SEND_GIFT"}""", 0L) is Parsed.Ignored)
        assertTrue(parsePacket("SEND_GIFT", sendData().put("giftName", "")) is Parsed.Ignored)
        assertTrue(parsePacket("SEND_GIFT", sendData().put("pb", "base64")) is Parsed.Unsupported)
    }

    @Test
    fun `图标规范化只接受 B站图床并安全升级 http 和协议相对地址`() {
        val cases = mapOf(
            "//i0.hdslb.com/bfs/live/gift.png" to ICON,
            "http://i0.hdslb.com/bfs/live/gift.png" to ICON,
            "http://i0.hdslb.com:80/bfs/live/gift.png" to ICON,
            "HTTPS://I0.HDSLB.COM/bfs/live/gift.png" to ICON,
            " https://hdslb.com/a.png " to "https://hdslb.com/a.png",
            "https://i1.biliimg.com/a.webp" to "https://i1.biliimg.com/a.webp",
            "https://biliimg.com/a.png" to "https://biliimg.com/a.png",
            "https://cn.test.bilivideo.com/a.png?v=1%202" to "https://cn.test.bilivideo.com/a.png?v=1%202",
            "https://bilivideo.com/a.png" to "https://bilivideo.com/a.png",
        )
        cases.forEach { (raw, expected) -> assertEquals(raw, expected, normalizeBilibiliGiftIconUrl(raw)) }
        assertTrue(normalizeBilibiliGiftIconUrl("https://i0.hdslb.com:443/a.png")!!.startsWith("https://"))
    }

    @Test
    fun `图标拒绝伪造后缀认证信息非标准端口和非法 URI`() {
        val rejected = listOf(
            "", "/relative.png", "https://example.com/a.png", "https://evilhdslb.com/a.png",
            "https://hdslb.com.evil.test/a.png", "https://i0.hdslb.com@evil.test/a.png",
            "https://user@i0.hdslb.com/a.png", "https://user:password@i0.hdslb.com/a.png",
            "https://i0.hdslb.com:8443/a.png", "http://i0.hdslb.com:443/a.png",
            "https://i0.hdslb.com:/a.png", "https://i0.hdslb.com/a b.png",
            "https://i0.hdslb.com/%zz.png", "https://i0.hdslb.com\\@evil.test/a.png",
            "https://127.0.0.1/a.png", "https:///i0.hdslb.com/a.png",
            "ftp://i0.hdslb.com/a.png", "javascript:alert(1)", "data:image/png;base64,abc",
        )
        rejected.forEach { raw -> assertNull(raw, normalizeBilibiliGiftIconUrl(raw)) }
    }

    @Test
    fun `图标表兼容全局和房间金银列表且优先 basic 次选 webp`() {
        val config = JSONObject("""
            {"code":0,"data":{
              "list":[
                {"id":1,"img_basic":"//i0.hdslb.com/basic.png","webp":"//i0.hdslb.com/other.webp"},
                {"id":2,"img_basic":"https://evil.test/a.png","webp":"http://i1.biliimg.com/fallback.webp"},
                {"id":3,"img_basic":"https://evil.test/a.png"},
                {"id":0,"img_basic":"//i0.hdslb.com/invalid.png"}],
              "room_gift_list":{
                "gold_list":[{"gift_id":4,"img_basic":"//i0.hdslb.com/gold.png"}],
                "silver_list":[{"id":5,"webp":"//i0.hdslb.com/silver.webp"}]}
            }}
        """.trimIndent())
        assertEquals(mapOf(1 to "https://i0.hdslb.com/basic.png", 2 to "https://i1.biliimg.com/fallback.webp",
            4 to "https://i0.hdslb.com/gold.png", 5 to "https://i0.hdslb.com/silver.webp"),
            parseGiftConfigJson(config))
        val nested = JSONObject("""{"data":{"room_gift_list":[{"list":[{"id":6,"img_basic":"//i0.hdslb.com/6.png"}]}]}}""")
        assertEquals(mapOf(6 to "https://i0.hdslb.com/6.png"), parseGiftConfigJson(nested))
        assertTrue(parseGiftConfigJson(JSONObject()).isEmpty())
        assertTrue(parseGiftConfigJson(JSONObject("""{"code":-1,"data":{"list":[]}}""")).isEmpty())
    }

    @Test
    fun `图标缓存合并全局表与房间表并在 TTL 内复用及到期刷新`() = runBlocking {
        var now = 0L
        var version = 1
        val calls = mutableListOf<String>()
        val cache = BilibiliGiftCatalogCache(ttlMillis = 1000L, clockMillis = { now })
        val fetcher: suspend (String) -> JSONObject = { url ->
            calls += url
            if (url.endsWith("room_id=0")) config(1 to ICON, 2 to "https://i0.hdslb.com/global.png")
            else config(1 to "https://i0.hdslb.com/room-$version.png")
        }
        cache.warmUp(101L, fetcher)
        assertEquals(listOf(CONFIG_URL + "0", CONFIG_URL + "101"), calls)
        assertEquals("https://i0.hdslb.com/room-1.png", cache.resolve(101L, 1))
        assertEquals("https://i0.hdslb.com/global.png", cache.resolve(101L, 2))
        assertEquals(ICON, cache.resolve(999L, 1))
        assertNull(cache.resolve(101L, 999))
        now = 999L
        cache.warmUp(101L, fetcher)
        assertEquals(2, calls.size)
        version = 2
        now = 1000L
        cache.warmUp(101L, fetcher)
        assertEquals(4, calls.size)
        assertEquals("https://i0.hdslb.com/room-2.png", cache.resolve(101L, 1))
    }

    @Test
    fun `图标缓存房间数量有界全局表独立保留`() = runBlocking {
        val cache = BilibiliGiftCatalogCache(maxRooms = 2)
        val fetcher: suspend (String) -> JSONObject = { url ->
            if (url.endsWith("room_id=0")) config(1 to ICON)
            else config(7 to "https://i0.hdslb.com/room.png")
        }
        for (room in 101L..103L) cache.warmUp(room, fetcher)
        assertNull(cache.resolve(101L, 7))
        assertEquals("https://i0.hdslb.com/room.png", cache.resolve(102L, 7))
        assertEquals(ICON, cache.resolve(101L, 1))
    }

    @Test
    fun `图标表网络错误和异常响应静默降级后仍允许重新获取`() = runBlocking {
        val cache = BilibiliGiftCatalogCache()
        cache.warmUp(201L) { throw IOException("模拟目录超时") }
        assertNull(cache.resolve(201L, 7))
        cache.warmUp(201L) { JSONObject("""{"code":-400,"message":"bad request"}""") }
        cache.warmUp(201L) { JSONObject("""{"code":0,"data":"broken"}""") }
        assertNull(cache.resolve(201L, 7))
        cache.warmUp(201L) { url ->
            if (url.endsWith("room_id=0")) throw IOException("只有全局表失败")
            config(7 to ICON)
        }
        assertEquals(ICON, cache.resolve(201L, 7))
        val globalOnly = BilibiliGiftCatalogCache()
        globalOnly.warmUp(202L) { url ->
            if (url.endsWith("room_id=0")) config(7 to ICON) else throw IOException("只有房间表失败")
        }
        assertEquals(ICON, globalOnly.resolve(202L, 7))
    }

    @Test
    fun `图标 TTL 刷新失败仍可用旧快照而不是清空目录`() = runBlocking {
        var now = 0L
        val cache = BilibiliGiftCatalogCache(ttlMillis = 100L, clockMillis = { now })
        cache.warmUp(203L) { config(7 to ICON) }
        now = 100L
        cache.warmUp(203L) { throw IOException("刷新失败") }
        assertEquals(ICON, cache.resolve(203L, 7))
        cache.warmUp(203L) { config(7 to "https://i0.hdslb.com/new.png") }
        assertEquals("https://i0.hdslb.com/new.png", cache.resolve(203L, 7))
    }

    @Test(timeout = 10_000L)
    fun `并发预热合并同表请求且取消不遗留占用状态`() = runBlocking {
        val cache = BilibiliGiftCatalogCache()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        val fetcher: suspend (String) -> JSONObject = { url ->
            calls += url
            if (url.endsWith("room_id=0")) {
                entered.complete(Unit)
                release.await()
            }
            config(7 to ICON)
        }
        val first = launch { cache.warmUp(301L, fetcher) }
        entered.await()
        val second = launch { cache.warmUp(301L, fetcher) }
        second.join()
        release.complete(Unit)
        first.join()
        assertEquals(2, calls.size)
        assertEquals(2, calls.distinct().size)
        val other = BilibiliGiftCatalogCache()
        val blocked = CompletableDeferred<Unit>()
        val cancelled = launch {
            other.warmUp(302L) { blocked.complete(Unit); awaitCancellation() }
        }
        blocked.await()
        cancelled.cancelAndJoin()
        assertTrue(cancelled.isCancelled)
        other.warmUp(302L) { config(7 to ICON) }
        assertEquals(ICON, other.resolve(302L, 7))
    }

    @Test
    fun `GiftMeta 完整字段 JSONL 往返且与表情勋章停留时间共存`() {
        val gift = GiftMeta("bilibili", 7, "小花", 3, "gold", 3500, "combo", ICON, 3, "盲盒", 5000)
        val event = item(price = 3, gift = gift).copy(atMillis = 3210L, user = "观众甲", uid = 123L,
            medalName = "粉丝团", medalLevel = 8, holdMillis = 2000L,
            emotes = mapOf("[赞]" to EmoteSpec(ICON, "赞")))
        val dir = temp.newFolder()
        val store = DanmakuStore.open(dir)
        store.append(event)
        store.finish()
        assertEquals(listOf(event), DanmakuStore.read(dir))
        val encoded = JSONObject(DanmakuStore.fileOf(dir).readText()).getJSONObject("g")
        assertEquals(setOf("sp", "id", "n", "c", "ct", "tc", "cb", "ic", "gl", "bn", "bp"), encoded.keySet())
        assertEquals(3500, encoded.getInt("tc"))
        assertEquals(1L, store.giftCount)
        assertEquals(1L, store.emoteCount)
    }

    @Test
    fun `旧 JSONL 和可选 g 字段按默认值读取损坏尾行可跳过`() {
        val dir = temp.newFolder()
        DanmakuStore.fileOf(dir).writeText("""
            {"t":1,"x":"旧弹幕","u":"用户","i":1,"k":"chat"}
            {"t":2,"x":"旧礼物","k":"gift","p":-1}
            {"t":3,"x":"空元数据","k":"gift","g":{}}
            {"t":4,"x":"部分元数据","k":"gift","g":{"sp":"bilibili","id":7,"tc":100}}
            {"t":5,"x":"非法元数据类型","k":"gift","g":"broken"}
            {"t":6,"x":
        """.trimIndent())
        val back = DanmakuStore.read(dir)
        assertEquals(5, back.size)
        assertNull(back[0].gift)
        assertNull(back[1].gift)
        assertEquals(-1, back[1].price)
        assertEquals(GiftMeta(), back[2].gift)
        assertEquals(GiftMeta(sourcePlatform = "bilibili", giftId = 7, totalCoin = 100), back[3].gift)
        assertNull(back[4].gift)
    }

    @Test
    fun `PRICE_UNKNOWN 负一确实落盘而零价格继续省略`() {
        val dir = temp.newFolder()
        val store = DanmakuStore.open(dir)
        store.append(item(price = -1))
        store.append(item(price = 0))
        store.finish()
        val lines = DanmakuStore.fileOf(dir).readLines().map(::JSONObject)
        assertEquals(-1, lines[0].getInt("p"))
        assertFalse(lines[1].has("p"))
        assertEquals(listOf(-1, 0), DanmakuStore.read(dir).map { it.price })
    }

    @Test
    fun `hasGiftBanners 精确区分新平台元数据和旧文件会话平台`() {
        fun session(vararg events: DanmakuItem) = temp.newFolder().also { dir ->
            DanmakuStore.open(dir).also { store -> events.forEach(store::append); store.finish() }
        }
        val oldOther = session(item(price = -1), item(price = 0))
        assertFalse(DanmakuStore.hasGiftBanners(oldOther))
        assertFalse(DanmakuStore.hasGiftBanners(oldOther, PlatformId.DOUYU))
        assertFalse(DanmakuStore.hasGiftBanners(oldOther, PlatformId.KUAISHOU))
        assertTrue(DanmakuStore.hasGiftBanners(oldOther, PlatformId.BILIBILI))
        val foreign = session(item(price = 30, gift = GiftMeta(sourcePlatform = "douyu")),
            item(price = 50, gift = GiftMeta(sourcePlatform = "kuaishou")))
        assertFalse(DanmakuStore.hasGiftBanners(foreign, PlatformId.BILIBILI))
        assertTrue(DanmakuStore.hasGiftBanners(session(item(gift = GiftMeta(sourcePlatform = "bilibili")))))
        assertTrue(DanmakuStore.hasGiftBanners(session(item(kind = DanmakuKind.MEMBER))))
        assertTrue(DanmakuStore.hasGiftBanners(session(item(price = 1))))
        assertFalse(DanmakuStore.hasGiftBanners(session(item(kind = DanmakuKind.CHAT),
            item(kind = DanmakuKind.SUPER_CHAT, price = 30))))
        val broken = temp.newFolder()
        DanmakuStore.fileOf(broken).writeText("not json \"k\":\"gift\"\n{\"k\":\"member\"")
        assertFalse(DanmakuStore.hasGiftBanners(broken))
        assertFalse(DanmakuStore.hasGiftBanners(temp.newFolder()))
    }

    @Test
    fun `giftCount 仅统计成功追加的礼物大航海不统计 SC 或关闭后追加`() {
        val store = DanmakuStore.open(temp.newFolder())
        listOf(item(gift = GiftMeta(sourcePlatform = "bilibili")), item(kind = DanmakuKind.MEMBER),
            item(price = 1), item(price = -1), item(kind = DanmakuKind.CHAT),
            item(kind = DanmakuKind.SUPER_CHAT, price = 30)).forEach(store::append)
        assertEquals(6L, store.count)
        assertEquals(3L, store.giftCount)
        store.finish()
        store.append(item(price = 10))
        assertEquals(3L, store.giftCount)
        assertEquals(6L, store.count)
    }

    @Test
    fun `录制门槛零一十元精确比较金瓜子银瓜子和旧未知价`() = runBlocking {
        val events = listOf(
            pricedGift("亚元", 100), pricedGift("一元", 1000), pricedGift("九点九九九元", 9999),
            pricedGift("十元", 10000), pricedGift("银瓜子", 500000, "silver"), pricedGift("免费", 0),
            item(price = -1).copy(text = "未知价"), item(price = 10).copy(text = "旧十元"),
            item(kind = DanmakuKind.MEMBER).copy(text = "大航海"),
            item(kind = DanmakuKind.CHAT).copy(text = "聊天"),
            item(kind = DanmakuKind.SUPER_CHAT, price = 30).copy(text = "SC"),
        )
        val expected = listOf(
            0 to listOf("亚元", "一元", "九点九九九元", "十元", "银瓜子", "免费", "未知价", "旧十元", "大航海", "聊天", "SC"),
            1 to listOf("一元", "九点九九九元", "十元", "未知价", "旧十元", "大航海", "聊天", "SC"),
            10 to listOf("十元", "未知价", "旧十元", "大航海", "聊天", "SC"),
        )
        for ((threshold, names) in expected) {
            val saved = record(events, minPrice = threshold)
            assertEquals("门槛 $threshold", names, saved.map { it.text })
            assertEquals(-1, saved.first { it.text == "未知价" }.price)
        }
        assertEquals(expected.first().second, record(events, minPrice = -1).map { it.text })
        assertEquals(listOf("未知价", "大航海", "聊天", "SC"), record(events, minPrice = Int.MAX_VALUE).map { it.text })
    }

    @Test
    fun `礼物总开关和房间覆盖只过滤 GIFT 大航海豁免`() = runBlocking {
        val events = listOf(pricedGift("礼物", 100), item(kind = DanmakuKind.MEMBER).copy(text = "大航海"))
        assertEquals(listOf("大航海"), record(events, allowGift = false).map { it.text })
        assertEquals(listOf("礼物", "大航海"), record(events, allowGift = false,
            overrides = RoomOverrides(recordDanmakuGift = SWITCH_ON)).map { it.text })
        assertEquals(listOf("大航海"), record(events, allowGift = true,
            overrides = RoomOverrides(recordDanmakuGift = SWITCH_OFF)).map { it.text })
    }

    @Test
    fun `协议去重门槛与落盘端到端不重复计费且保留盲盒图标大航海`() = runBlocking {
        val tracker = BilibiliGiftTracker(clockMillis = { 0L })
        val packets = listOf(
            "SEND_GIFT" to sendData().put("total_coin", 100).put("price", 100).put("batch_combo_id", "batch"),
            "COMBO_SEND" to comboData(1, 100),
            "COMBO_SEND" to comboData(3, 2100),
            "GUARD_BUY" to guardData(),
            "USER_TOAST_MSG" to toastData(),
            "SEND_GIFT" to sendData().put("giftName", "盲盒礼物").put("blind_gift",
                JSONObject().put("original_gift_name", "盲盒").put("original_gift_price", 5000)),
        )
        val parsed = packets.mapIndexedNotNull { index, (cmd, data) ->
            (DanmakuParser.parse(packet(cmd, data), index * 1000L, { ICON }, tracker) as? Parsed.Item)?.value
        }
        assertEquals(4, parsed.size)
        val saved = record(parsed, minPrice = 1)
        assertEquals(listOf("小花 ×2", "舰长", "盲盒礼物（盲盒）"), saved.map { it.text })
        assertEquals(listOf(2000L, 3000L, 5000L), saved.map { it.atMillis })
        assertEquals(listOf(2000, 198000, 1000), saved.map { it.giftMeta().totalCoin })
        assertTrue(saved.all { it.giftIconUrl() == ICON })
        assertEquals("盲盒", saved.last().giftMeta().blindBoxName)
    }

    private fun DanmakuItem.giftMeta(): GiftMeta = requireNotNull(gift) { "应保留结构化礼物信息" }

    private fun item(kind: DanmakuKind = DanmakuKind.GIFT, price: Int = 0, gift: GiftMeta? = null) =
        DanmakuItem(100L, "礼物", "观众", 42L, kind = kind, price = price, gift = gift)

    private fun sendData() = JSONObject("""{"uid":42,"uname":"观众","giftId":7,"giftName":"小花","num":1,"coin_type":"gold","price":1000,"total_coin":1000}""")

    private fun comboData(num: Int, coin: Int) = JSONObject().put("uid", 42L).put("uname", "观众")
        .put("gift_id", 7).put("gift_name", "小花").put("combo_num", num)
        .put("combo_total_coin", coin).put("batch_combo_id", "batch")

    private fun guardData() = JSONObject("""{"uid":42,"username":"观众","gift_id":10001,"gift_name":"舰长","guard_level":3,"num":1,"price":198000}""")

    private fun toastData() = JSONObject("""{"uid":42,"username":"观众","guard_level":3,"role_name":"舰长","num":1,"unit":"月","price":198000}""")

    private fun packet(cmd: String, data: JSONObject): String = JSONObject().put("cmd", cmd).put("data", data).toString()

    private fun parsePacket(cmd: String, data: JSONObject, tracker: BilibiliGiftTracker? = null): Parsed =
        DanmakuParser.parse(packet(cmd, data), 1234L, giftTracker = tracker)

    private fun parseItem(
        cmd: String,
        data: JSONObject,
        tracker: BilibiliGiftTracker? = null,
        resolver: ((Int) -> String?)? = null,
    ): DanmakuItem {
        val parsed = DanmakuParser.parse(packet(cmd, data), 1234L, resolver, tracker)
        assertTrue("$cmd 应能解析为事件", parsed is Parsed.Item)
        return (parsed as Parsed.Item).value
    }

    private fun config(vararg icons: Pair<Int, String>): JSONObject {
        val list = org.json.JSONArray()
        icons.forEach { (id, url) -> list.put(JSONObject().put("id", id).put("img_basic", url)) }
        return JSONObject().put("code", 0).put("data", JSONObject().put("list", list))
    }

    private fun pricedGift(name: String, totalCoin: Int, coinType: String = "gold"): DanmakuItem =
        parseItem("SEND_GIFT", sendData().put("giftName", name).put("price", 0)
            .put("total_coin", totalCoin).put("coin_type", coinType))

    private suspend fun record(
        events: List<DanmakuItem>,
        minPrice: Int = 0,
        allowGift: Boolean = true,
        overrides: RoomOverrides = RoomOverrides(),
    ): List<DanmakuItem> {
        val client = object : DanmakuClient {
            override val id = PlatformId.BILIBILI
            override suspend fun run(roomId: String, onItem: (DanmakuItem) -> Unit) {
                assertEquals("offline-room", roomId)
                events.forEach(onItem)
            }
        }
        val dir = temp.newFolder()
        collectRecordedDanmaku(client, "offline-room", dir, overrides, allowGift, true, minPrice)
        return DanmakuStore.read(dir)
    }

    private companion object {
        const val ICON = "https://i0.hdslb.com/bfs/live/gift.png"
        const val CONFIG_URL = "https://api.live.bilibili.com/xlive/web-room/v1/giftPanel/giftConfig?platform=pc&room_id="
    }
}
