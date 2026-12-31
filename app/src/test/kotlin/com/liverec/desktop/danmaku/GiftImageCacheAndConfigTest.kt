package com.liverec.desktop.danmaku

import androidx.compose.ui.graphics.ImageBitmap
import com.liverec.desktop.data.ConfigCodec
import com.liverec.desktop.data.ConfigTransfer
import com.liverec.desktop.data.MonitorConfig
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GiftImageCacheAndConfigTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `B站图床白名单允许官方 HTTPS 主域子域与标准端口`() {
        val allowed = listOf(
            "https://i0.hdslb.com/bfs/live/gift.png",
            "https://s1.hdslb.com/bfs/live/gift.png",
            "https://hdslb.com/gift.png",
            "https://biliimg.com/gift.png",
            "https://i0.biliimg.com/gift.png",
            "https://bilivideo.com/gift.png",
            "https://cdn.bilivideo.com/gift.png",
            "https://i0.hdslb.com:443/gift.png",
            "HTTPS://I0.HDSLB.COM/gift.png",
            "//i0.hdslb.com/bfs/live/gift.png",
        )
        allowed.forEach { url ->
            assertTrue("应允许官方 HTTPS 图床：$url", EmoteImages.isAllowedBilibiliAssetUrl(url))
            assertNotNull("应能归一化官方图床：$url", EmoteImages.normalizeGiftIconUrl(url))
        }
    }

    @Test
    fun `B站图床白名单拒绝伪域名本地协议用户信息与非常规端口`() {
        val rejected = listOf(
            "https://evil.com/gift.png",
            "https://hdslb.com.evil.com/gift.png",
            "https://evilhdslb.com/gift.png",
            "https://biliimg.com.evil.com/gift.png",
            "https://bilivideo.com.evil.com/gift.png",
            "https://evil.com/gift.png?host=i0.hdslb.com",
            "file://i0.hdslb.com/gift.png",
            "file:///tmp/gift.png",
            "http://127.0.0.1/gift.png",
            "https://127.0.0.1/gift.png",
            "https://i0.hdslb.com@evil.com/gift.png",
            "https://evil.com@i0.hdslb.com/gift.png",
            "https://user:password@i0.hdslb.com/gift.png",
            "https://@i0.hdslb.com/gift.png",
            "//user@i0.hdslb.com/gift.png",
            "https://i0.hdslb.com:8443/gift.png",
            "http://i0.hdslb.com:80/gift.png",
            "https://i0.hdslb.com:invalid/gift.png",
            "https://i0.hdslb.com./gift.png",
            "https://i0.hdslb.com\\@evil.com/gift.png",
            "https:///gift.png",
            "not a URL",
            "",
        )
        rejected.forEach { url ->
            assertFalse("不应允许非法图床：$url", EmoteImages.isAllowedBilibiliAssetUrl(url))
            assertNull("非法图床不应被归一化为可用链接：$url", EmoteImages.normalizeGiftIconUrl(url))
        }
    }

    @Test
    fun `礼物 URL 归一化升级协议但严格校验函数不放行明文 HTTP`() {
        assertFalse(EmoteImages.isAllowedBilibiliAssetUrl("http://i0.hdslb.com/gift.png"))
        assertEquals(
            "https://i0.hdslb.com/gift.png",
            EmoteImages.normalizeGiftIconUrl(" //i0.hdslb.com/gift.png "),
        )
        assertEquals(
            "https://s1.hdslb.com/gift.png",
            EmoteImages.normalizeGiftIconUrl("http://s1.hdslb.com/gift.png"),
        )
        assertEquals(
            "https://i0.biliimg.com/gift.png",
            EmoteImages.normalizeGiftIconUrl("HTTP://i0.biliimg.com/gift.png"),
        )
        assertEquals(
            "https://i0.hdslb.com/a%20b.png?size=1%2F2#icon",
            EmoteImages.normalizeGiftIconUrl("http://i0.hdslb.com/a%20b.png?size=1%2F2#icon"),
        )
        // 旧表情入口仍允许 HTTP，不把礼物图床限制反向施加到聊天表情。
        assertEquals("http://evil.com/emote.png", EmoteImages.normalizeUrl("http://evil.com/emote.png"))
    }

    @Test(timeout = 15_000L)
    fun `礼物渐进预载先命中磁盘并以归一化 URL 复用内存且忽略外链缓存`() = runBlocking {
        val dir = tmp.newFolder("gift_progressive")
        val url = "https://i0.hdslb.com/bfs/live/gift-progressive-cache.png"
        val external = "https://evil.com/gift-progressive-cache.png"
        val png = encodePng(48, 32)
        val cacheFile = File(dir, EmoteImages.cacheName(url)).apply { writeBytes(png) }
        File(dir, EmoteImages.cacheName(external)).writeBytes(png)
        val snapshots = mutableListOf<Map<String, ImageBitmap>>()

        EmoteImages.preloadProgressiveUrls(
            urls = listOf(" //i0.hdslb.com/bfs/live/gift-progressive-cache.png ", url,
                "http://i0.hdslb.com/bfs/live/gift-progressive-cache.png", external),
            cacheDir = dir,
            emitIntervalMillis = 0L,
        ) { snapshots += it }

        assertTrue("磁盘命中应立即回调", snapshots.isNotEmpty())
        assertEquals(setOf(url), snapshots.first().keys)
        assertEquals(setOf(url), snapshots.last().keys)
        assertTrue("所有回调都不应包含非法外链", snapshots.all { external !in it })
        val bitmap = snapshots.last().getValue(url)
        assertEquals(48, bitmap.width)
        assertEquals(32, bitmap.height)
        assertSame(bitmap, EmoteImages.cachedComposeBitmap(url))
        assertSame(bitmap, EmoteImages.cachedComposeBitmap("//i0.hdslb.com/bfs/live/gift-progressive-cache.png"))
        assertTrue(cacheFile.delete())

        val memorySnapshots = mutableListOf<Map<String, ImageBitmap>>()
        EmoteImages.preloadProgressiveUrls(listOf(url), cacheDir = dir) { memorySnapshots += it }
        assertSame("删掉磁盘缓存后应直接复用同一内存位图", bitmap, memorySnapshots.first()[url])
        assertFalse("内存命中不应重新下载落盘", cacheFile.exists())
    }

    @Test(timeout = 15_000L)
    fun `非白名单 URL 在查磁盘和下载前被过滤且空批次回调终态`() = runBlocking {
        val dir = File(tmp.root, "rejected_urls_must_not_create_cache")
        val urls = listOf("https://evil.com/gift.png", "file:///tmp/gift.png", "http://127.0.0.1/gift.png")
        val snapshots = mutableListOf<Map<String, ImageBitmap>>()

        EmoteImages.preloadProgressiveUrls(urls, cacheDir = dir) { snapshots += it }
        assertEquals(1, snapshots.size)
        assertTrue(snapshots.single().isEmpty())
        EmoteImages.preloadSkiaUrls(urls, cacheDir = dir).use { loaded ->
            assertTrue(loaded.images.isEmpty())
        }
        assertFalse("被拒绝的批次不应进入会创建目录的下载流程", dir.exists())
        assertNull(EmoteImages.cachedComposeBitmap("file:///tmp/gift.png"))
    }

    @Test(timeout = 15_000L)
    fun `关闭图床限制可读取外部本地缓存但不能污染默认白名单预载`() = runBlocking {
        val dir = tmp.newFolder("gift_unrestricted")
        val url = "https://assets.example.invalid/gift-unrestricted.png"
        File(dir, EmoteImages.cacheName(url)).writeBytes(encodePng(20, 12))
        var unrestricted = emptyMap<String, ImageBitmap>()
        EmoteImages.preloadProgressiveUrls(listOf(url), cacheDir = dir, requireBilibiliHost = false) {
            unrestricted = it
        }
        assertEquals(20, unrestricted.getValue(url).width)
        EmoteImages.preloadSkiaUrls(listOf(url), cacheDir = dir, requireBilibiliHost = false).use { loaded ->
            assertEquals(12, loaded.images.getValue(url).height)
        }

        var restricted = unrestricted
        EmoteImages.preloadProgressiveUrls(listOf(url), cacheDir = dir) { restricted = it }
        assertTrue("严格模式不能复用宽松模式写入的非法图床内存命中", restricted.isEmpty())
        EmoteImages.preloadSkiaUrls(listOf(url), cacheDir = dir).use { loaded ->
            assertTrue("严格模式不能读取非法图床磁盘缓存", loaded.images.isEmpty())
        }
    }

    @Test(timeout = 15_000L)
    fun `礼物 Skia 预载命中磁盘且 close 确定性释放原生句柄并允许重复关闭`() {
        val dir = tmp.newFolder("gift_skia")
        val url = "https://s1.hdslb.com/bfs/live/gift-skia-cache.png"
        val external = "https://hdslb.com.evil.com/gift-skia-cache.png"
        val png = encodePng(60, 40)
        File(dir, EmoteImages.cacheName(url)).writeBytes(png)
        File(dir, EmoteImages.cacheName(external)).writeBytes(png)

        val loaded = EmoteImages.preloadSkiaUrls(
            urls = listOf("http://s1.hdslb.com/bfs/live/gift-skia-cache.png", url, external),
            cacheDir = dir,
        )
        try {
            assertEquals(setOf(url), loaded.images.keys)
            val image = loaded.images.getValue(url)
            assertEquals(60, image.width)
            assertEquals(40, image.height)
            assertEquals(1.5f, loaded.aspects.getValue(url), 0.0001f)
            assertEquals(60, image.width)
        } finally {
            loaded.close()
        }
        assertTrue("close 后原生图像应已释放", loaded.images.getValue(url).isClosed)
        loaded.close()
        assertTrue(loaded.images.getValue(url).isClosed)
    }

    @Test(timeout = 15_000L)
    fun `聊天表情 LRU 填满时不会挤掉礼物图标内存缓存`() = runBlocking {
        val giftDir = tmp.newFolder("gift_lru")
        val giftUrl = "https://i0.hdslb.com/bfs/live/gift-lru-isolation.png"
        val png = encodePng(2, 2)
        File(giftDir, EmoteImages.cacheName(giftUrl)).writeBytes(png)
        var gifts = emptyMap<String, ImageBitmap>()
        EmoteImages.preloadProgressiveUrls(listOf(giftUrl), cacheDir = giftDir) { gifts = it }
        val gift = gifts.getValue(giftUrl)

        val emoteDir = tmp.newFolder("chat_emote_lru")
        val specs = (0..EmoteImages.MEMORY_MAX).associate { index ->
            val url = "https://i0.hdslb.com/bfs/live/chat-lru-isolation-$index.png"
            File(emoteDir, EmoteImages.cacheName(url)).writeBytes(png)
            "[表情$index]" to EmoteSpec(url, "表情$index")
        }
        val emotes = EmoteImages.preloadProgressive(
            items = listOf(DanmakuItem(0L, "表情缓存测试", user = "tester", uid = 1L, emotes = specs)),
            dir = emoteDir,
        ) {}
        assertEquals(EmoteImages.MEMORY_MAX + 1, emotes.size)
        assertSame("聊天表情与礼物应使用各自独立的 LRU", gift, EmoteImages.cachedComposeBitmap(giftUrl))
    }

    @Test
    fun `礼物门槛清理负数为零且保留零与正数并保持默认一元`() {
        assertEquals(1, MonitorConfig().sanitized().minGiftPriceRmb)
        assertEquals(0, MonitorConfig(minGiftPriceRmb = -1).sanitized().minGiftPriceRmb)
        assertEquals(0, MonitorConfig(minGiftPriceRmb = Int.MIN_VALUE).sanitized().minGiftPriceRmb)
        assertEquals(0, MonitorConfig(minGiftPriceRmb = 0).sanitized().minGiftPriceRmb)
        assertEquals(100, MonitorConfig(minGiftPriceRmb = 100).sanitized().minGiftPriceRmb)
    }

    @Test
    fun `配置 JSON 往返保留礼物开关与零元门槛且旧配置默认一元`() {
        val encoded = ConfigCodec.encodeConfig(MonitorConfig(recordDanmakuGift = true, minGiftPriceRmb = 0))
        assertTrue(encoded.getBoolean("recordDanmakuGift"))
        assertEquals(0, encoded.getInt("minGiftPriceRmb"))
        val decoded = ConfigCodec.decodeConfig(JSONObject(encoded.toString()))
        assertTrue(decoded.recordDanmakuGift)
        assertEquals(0, decoded.minGiftPriceRmb)
        assertEquals(1, ConfigCodec.decodeConfig(JSONObject()).minGiftPriceRmb)
        assertEquals(0, ConfigCodec.decodeConfig(JSONObject().put("minGiftPriceRmb", -10)).minGiftPriceRmb)
    }

    @Test
    fun `跨端导出解析和应用导入完整还原礼物开关与零元门槛`() {
        val exported = ConfigTransfer.export(
            config = MonitorConfig(recordDanmakuGift = true, minGiftPriceRmb = 0),
            streamers = emptyList(),
            nowMillis = 1_700_000_000_000L,
        )
        val root = JSONObject(exported)
        assertEquals("liverec-config", root.getString("kind"))
        assertEquals(1, root.getInt("version"))
        assertTrue(root.getJSONObject("config").getBoolean("recordDanmakuGift"))
        assertEquals(0, root.getJSONObject("config").getInt("minGiftPriceRmb"))
        val parsed = ConfigTransfer.parse(exported)!!
        val parsedCfg = checkNotNull(parsed.config)
        assertTrue(parsedCfg.recordDanmakuGift)
        assertEquals(0, parsedCfg.minGiftPriceRmb)
        val merged = ConfigTransfer.applyImportedConfig(
            local = MonitorConfig(recordDanmakuGift = false, minGiftPriceRmb = 50),
            imported = parsed,
        )
        assertTrue(merged.recordDanmakuGift)
        assertEquals(0, merged.minGiftPriceRmb)
    }

    @Test
    fun `跨端增量导入区分显式零元与缺失字段不覆盖本地礼物偏好`() {
        val local = MonitorConfig(recordDanmakuGift = true, minGiftPriceRmb = 10)
        val zeroOnly = ConfigTransfer.parse(
            """{"kind":"liverec-config","version":1,"config":{"minGiftPriceRmb":0},"streamers":[]}""",
        )!!
        val mergedZero = ConfigTransfer.applyImportedConfig(local, zeroOnly)
        assertEquals(0, mergedZero.minGiftPriceRmb)
        assertTrue(mergedZero.recordDanmakuGift)

        val switchOnly = ConfigTransfer.parse(
            """{"kind":"liverec-config","version":1,"config":{"recordDanmakuGift":false},"streamers":[]}""",
        )!!
        val mergedSwitch = ConfigTransfer.applyImportedConfig(local, switchOnly)
        assertEquals(10, mergedSwitch.minGiftPriceRmb)
        assertFalse(mergedSwitch.recordDanmakuGift)
    }

    private fun encodePng(width: Int, height: Int): ByteArray =
        Surface.makeRaster(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL)).use { surface ->
            surface.canvas.clear(0xFF22AA66.toInt())
            surface.makeImageSnapshot().use { image ->
                image.encodeToData(EncodedImageFormat.PNG)?.use { it.bytes }
                    ?: error("无法编码测试 PNG")
            }
        }
}
