package com.liverec.desktop.danmaku

import com.liverec.desktop.core.Http
import com.liverec.desktop.danmaku.bilibili.DanmakuParser
import com.liverec.desktop.danmaku.bilibili.Parsed
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class BilibiliEmotePipelineTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `B站行内表情、房间大表情与兜底解析 端到端走到排轨切出表情段`() {
        val inlineJson = """
            {
              "cmd": "DANMU_MSG",
              "info": [
                [0, 1, 25, 16777215, 0, 0, 0, "", 0, 0, 0, "", 0, "{}", "{}", {
                  "extra": "{\"dm_type\":0,\"emots\":{\"[大笑]\":{\"url\":\"//i0.hdslb.com/bfs/live/a.png\",\"descript\":\"[大笑]\"}}}",
                  "user": {"uid": 1001, "base": {"name": "观众甲"}}
                }],
                "太离谱了[大笑][大笑]",
                [1001, "观众甲"]
              ]
            }
        """.trimIndent()

        val bigEmoteJson = """
            {
              "cmd": "DANMU_MSG",
              "info": [
                [0, 1, 25, 16777215, 0, 0, 0, "", 0, 0, 0, "", 1, {"url": "http://i0.hdslb.com/bfs/live/big.png"}, "{}", {
                  "extra": "{\"dm_type\":1,\"emots\":null}",
                  "user": {"uid": 1002, "base": {"name": "观众乙"}}
                }],
                "害怕",
                [1002, "观众乙"]
              ]
            }
        """.trimIndent()

        // extra 缺失或为 "{}" 时，info[0][12] == 1 且 info[0][13].url 存在的兜底场景
        val fallbackBigEmoteJson = """
            {
              "cmd": "DANMU_MSG",
              "info": [
                [0, 1, 25, 16777215, 0, 0, 0, "", 0, 0, 0, "", 1, {"url": "//i0.hdslb.com/bfs/live/big2.png"}, "{}", {
                  "extra": "{}"
                }],
                "笑死",
                [1003, "观众丙"]
              ]
            }
        """.trimIndent()

        val parsed = listOf(inlineJson, bigEmoteJson, fallbackBigEmoteJson).mapIndexed { i, raw ->
            (DanmakuParser.parse(raw, (i + 1) * 1000L) as Parsed.Item).value
        }

        assertEquals(
            "协议相对 URL 应自动补全 https:",
            "https://i0.hdslb.com/bfs/live/a.png",
            parsed[0].emotes["[大笑]"]?.url,
        )
        assertEquals("http://i0.hdslb.com/bfs/live/big.png", parsed[1].emotes["害怕"]?.url)
        assertEquals("https://i0.hdslb.com/bfs/live/big2.png", parsed[2].emotes["笑死"]?.url)

        val dir = tmp.newFolder("session_emote_e2e")
        val store = DanmakuStore.open(dir)
        parsed.forEach(store::append)
        store.finish()

        val back = DanmakuStore.read(dir)
        assertEquals(3, back.size)
        val aspects = EmoteImages.urlsOf(back).associateWith { 1f }
        val track = DanmakuTrack.build(
            source = back,
            laneCount = 10,
            viewWidthPx = 1920f,
            textSizePx = 36f,
            measure = { it.length * 36f },
            emoteAspects = aspects,
        )

        assertEquals(3, track.emoteStats.itemCount)
        assertEquals(2, track.emoteStats.wholeCount)
        assertEquals(4, track.emoteStats.segmentCount)
        assertEquals(0, track.emoteStats.degradedCount)
    }

    @Test
    fun `去重折叠不会把纯文字和同名大表情混在一起导致丢图`() {
        val bigSpec = EmoteSpec("https://i0.hdslb.com/bfs/live/fear.png", "害怕")
        val items = listOf(
            DanmakuItem(100L, "害怕", "u1", 1L), // 纯文字
            DanmakuItem(300L, "害怕", "u2", 2L, emotes = mapOf("害怕" to bigSpec)), // 大表情 1
            DanmakuItem(500L, "害怕", "u3", 3L, emotes = mapOf("害怕" to bigSpec)), // 大表情 2
            DanmakuItem(700L, "害怕", "u4", 4L), // 纯文字 2
        )

        val collapsed = collapseDuplicateDanmaku(items, windowMillis = 3000L)
        assertEquals(2, collapsed.size)
        assertEquals("害怕 (x2)", collapsed[0].text)
        assertTrue("纯文字组不应带表情", collapsed[0].emotes.isEmpty())
        assertEquals("害怕 (x2)", collapsed[1].text)
        assertEquals(bigSpec, collapsed[1].emotes["害怕"])
    }

    @Test
    fun `Http preferIpv4 在双栈下优先保留 IPv4，纯 IPv6 时平滑回退`() {
        val v4 = InetAddress.getByName("43.141.109.19")
        val v6 = InetAddress.getByName("240e:96c:1::1")

        assertEquals(listOf(v4), Http.preferIpv4(listOf(v6, v4)))
        assertEquals(listOf(v6), Http.preferIpv4(listOf(v6)))
    }

    @Test
    fun `Skia 解码同时支持 PNG 与 WebP 表情图`() {
        val pngBytes = encodeSolidImage(48, 32, 0xFF00CC66.toInt(), EncodedImageFormat.PNG)
        val webpBytes = encodeSolidImage(64, 64, 0xFFFF33AA.toInt(), EncodedImageFormat.WEBP)

        EmoteImages.decodeSkiaImage(pngBytes).use { img ->
            assertNotNull("PNG 应可解码", img)
            assertEquals(48, img!!.width)
            assertEquals(32, img.height)
        }
        EmoteImages.decodeSkiaImage(webpBytes).use { img ->
            assertNotNull("WebP 应可解码（旧版 ImageIO 会返回 null）", img)
            assertEquals(64, img!!.width)
            assertEquals(64, img.height)
        }
        assertNotNull("Compose ImageBitmap 应能直接解码 WebP", EmoteImages.decodeComposeBitmap(webpBytes))
    }

    @Test
    fun `渐进式加载先秒出磁盘缓存 单个慢链接失败不拖垮其它表情`() = runBlocking {
        val dir = tmp.newFolder("emote_progressive")
        val urlCached = "https://i0.hdslb.com/bfs/garb/cached.png"
        val urlFast = "https://i0.hdslb.com/bfs/garb/fast.png"
        val urlBroken = "https://i0.hdslb.com/bfs/garb/broken.png"

        val pngA = encodeSolidImage(32, 32, 0xFF11AA22.toInt(), EncodedImageFormat.PNG)
        val pngB = encodeSolidImage(32, 32, 0xFF2244FF.toInt(), EncodedImageFormat.PNG)
        File(dir, EmoteImages.cacheName(urlCached)).writeBytes(pngA)

        // 先测本地磁盘缓存秒出
        val diskOnly = EmoteImages.loadFromDiskOnly(listOf(urlCached, urlFast, urlBroken), dir) { it.size }
        assertEquals(mapOf(urlCached to pngA.size), diskOnly)

        // 再测缺失项并发加载 + 坏链接隔离 + 增量回调
        val progressSizes = CopyOnWriteArrayList<Int>()
        val calls = AtomicInteger(0)
        val loaded = EmoteImages.loadProgressive(
            urls = listOf(urlFast, urlBroken),
            dir = dir,
            fetch = { url ->
                calls.incrementAndGet()
                if (url == urlBroken) {
                    delay(40)
                    throw IOException("simulated timeout")
                }
                pngB
            },
            decode = { bytes -> bytes.size.takeIf { it > 0 } },
            emitIntervalMillis = 0L,
            initial = diskOnly,
            onProgress = { snapshot -> progressSizes += snapshot.size },
        )

        assertEquals(2, calls.get())
        assertEquals(mapOf(urlFast to pngB.size), loaded)
        assertTrue("成功下载后应增量回调包含缓存+新图", progressSizes.any { it >= 2 })
    }

    @Test
    fun `损坏的磁盘缓存会被自动清理并在下次重新下载`() = runBlocking {
        val dir = tmp.newFolder("emote_corrupt")
        val url = "https://i0.hdslb.com/bfs/garb/recover.png"
        val cacheFile = File(dir, EmoteImages.cacheName(url))
        cacheFile.writeBytes("not-a-valid-image".toByteArray())

        val diskHits = EmoteImages.loadFromDiskOnly(listOf(url), dir, decode = EmoteImages::decodeSkiaImage)
        assertTrue("坏缓存不应命中", diskHits.isEmpty())
        assertTrue("坏缓存应被立即删除", !cacheFile.exists())

        val validPng = encodeSolidImage(24, 24, 0xFF3388EE.toInt(), EncodedImageFormat.PNG)
        val fetched = EmoteImages.load(listOf(url), dir, fetch = { validPng }, decode = EmoteImages::decodeSkiaImage)
        try {
            assertEquals(1, fetched.size)
            assertTrue("重下成功后应原子落盘", cacheFile.isFile && cacheFile.length() > 0L)
        } finally {
            fetched.values.forEach { it.close() }
        }
    }

    private fun encodeSolidImage(
        width: Int,
        height: Int,
        argb: Int,
        format: EncodedImageFormat,
    ): ByteArray {
        val surface = Surface.makeRaster(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
        try {
            Paint().use { paint ->
                paint.color = argb
                surface.canvas.drawRect(Rect.makeWH(width.toFloat(), height.toFloat()), paint)
            }
            surface.makeImageSnapshot().use { img ->
                return img.encodeToData(format)?.bytes
                    ?: error("无法编码测试图片格式 $format")
            }
        } finally {
            surface.close()
        }
    }
}
