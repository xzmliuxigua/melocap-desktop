package com.liverec.desktop.danmaku

import com.liverec.desktop.data.ConfigCodec
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.formatDanmakuOffsetLabel
import com.liverec.desktop.editing.EditingExportController
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.postprocess.DanmakuOverlayRenderer
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.ImageInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuOffsetTest {

    private fun solidEmote(argb: Int): SkiaImage {
        val bmp = Bitmap()
        bmp.allocPixels(ImageInfo(32, 32, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
        val pixels = ByteArray(32 * 32 * 4)
        val a = ((argb ushr 24) and 0xFF).toByte()
        val r = ((argb ushr 16) and 0xFF).toByte()
        val g = ((argb ushr 8) and 0xFF).toByte()
        val b = (argb and 0xFF).toByte()
        for (i in pixels.indices step 4) {
            pixels[i] = b
            pixels[i + 1] = g
            pixels[i + 2] = r
            pixels[i + 3] = a
        }
        bmp.installPixels(pixels)
        return SkiaImage.makeFromBitmap(bmp).also { bmp.close() }
    }

    @Test
    fun `DanmakuStyleConfig 钳位并编解码 offsetMillis 与友好读数`() {
        assertEquals(-60_000L, DanmakuStyleConfig(offsetMillis = -99_000L).sanitized().offsetMillis)
        assertEquals(60_000L, DanmakuStyleConfig(offsetMillis = 120_000L).sanitized().offsetMillis)
        assertEquals("提前 2.5s", formatDanmakuOffsetLabel(-2_500L))
        assertEquals("不偏移", formatDanmakuOffsetLabel(0L))
        assertEquals("延后 1.5s", formatDanmakuOffsetLabel(1_500L))

        val root = org.json.JSONObject()
        ConfigCodec.encodeDanmakuStyle(root, DanmakuStyleConfig(offsetMillis = -3_500L))
        val decodedNeg = ConfigCodec.decodeDanmakuStyle(root.getJSONObject("danmakuStyle"))
        assertEquals(-3_500L, decodedNeg.offsetMillis)

        val rootPos = org.json.JSONObject()
        ConfigCodec.encodeDanmakuStyle(rootPos, DanmakuStyleConfig(offsetMillis = 4_500L))
        val decodedPos = ConfigCodec.decodeDanmakuStyle(rootPos.getJSONObject("danmakuStyle"))
        assertEquals(4_500L, decodedPos.offsetMillis)
    }

    @Test
    fun `DanmakuOverlayRenderer 严格按 offsetMillis 提前或延后出屏时刻`() {
        val url = "https://i0.hdslb.com/bfs/garb/offset_test.png"
        val img = solidEmote(0xFFFF00FF.toInt())
        val items = listOf(
            DanmakuItem(
                atMillis = 5_000L,
                text = "[测试]",
                user = "u",
                uid = 1L,
                emotes = mapOf("[测试]" to EmoteSpec(url, "[测试]")),
            ),
        )
        try {
            // 提前 2 秒：原本 5.0s 出现的弹幕应在 3.0s 就入场
            DanmakuOverlayRenderer(
                videoWidth = 640,
                videoHeight = 360,
                items = items,
                emoteImages = mapOf(url to img),
                style = DanmakuStyleConfig(offsetMillis = -2_000L),
                includeNormal = true,
                includeSuperChat = false,
            ).use { early ->
                assertFalse("提前 2s 时在 1.5s 尚未出现", early.renderFrame(1_500L))
                assertTrue("提前 2s 时在 3.5s 应已在画面中", early.renderFrame(3_500L))
            }

            // 延后 2 秒：原本 5.0s 出现的弹幕应延迟到 7.0s 才入场
            DanmakuOverlayRenderer(
                videoWidth = 640,
                videoHeight = 360,
                items = items,
                emoteImages = mapOf(url to img),
                style = DanmakuStyleConfig(offsetMillis = 2_000L),
                includeNormal = true,
                includeSuperChat = false,
            ).use { late ->
                assertFalse("延后 2s 时在 5.5s 尚未出现", late.renderFrame(5_500L))
                assertTrue("延后 2s 时在 7.5s 应已在画面中", late.renderFrame(7_500L))
            }
        } finally {
            img.close()
        }
    }

    @Test
    fun `DanmakuExport toAss 与 toCombinedAss 按 offsetMillis 平移时间轴并安全裁剪负时刻`() {
        val items = listOf(
            DanmakuItem(atMillis = 5_000L, text = "前排测试弹幕", user = "u1", uid = 1L),
            DanmakuItem(atMillis = 500L, text = "片头测试", user = "u2", uid = 2L),
        )

        val delayedAss = DanmakuExport.toAss(
            items = items,
            width = 1280,
            height = 720,
            style = DanmakuStyleConfig(offsetMillis = 2_000L),
        )
        assertTrue("延后 2s 后 5s 弹幕应从 0:00:07.00 开始", delayedAss.contains("Dialogue: 0,0:00:07.00,"))

        val earlyCombined = DanmakuExport.toCombinedAss(
            items = items,
            width = 1280,
            height = 720,
            style = DanmakuStyleConfig(offsetMillis = -2_000L),
        )
        assertTrue("提前 2s 后 5s 弹幕应从 0:00:03.00 开始", earlyCombined.contains("Dialogue: 0,0:00:03.00,"))
        assertTrue("原本 0.5s 提前 2s 后仍部分留在 t>=0，应从 0:00:00.00 安全裁剪切入", earlyCombined.contains("Dialogue: 0,0:00:00.00,"))
        assertFalse("ASS 对话不能含负时间戳", earlyCombined.contains("Dialogue: 0,-"))
    }

    @Test
    fun `快捷切片结合 offsetMillis 捕获移入窗口的弹幕 SC 与礼物且不重复偏移`() {
        val url = "https://i0.hdslb.com/bfs/garb/quick_clip_offset.png"
        val emoteItem = DanmakuItem(
            atMillis = 7_000L,
            text = "[测试]",
            user = "u",
            uid = 1L,
            emotes = mapOf("[测试]" to EmoteSpec(url, "[测试]")),
        )
        val scItem = DanmakuItem(
            atMillis = 25_000L,
            text = "提前进入的SC",
            user = "s",
            uid = 2L,
            kind = DanmakuKind.SUPER_CHAT,
            holdMillis = 10_000L,
            price = 50,
        )
        val giftItem = DanmakuItem(
            atMillis = 6_000L,
            text = "送出小心心",
            user = "g",
            uid = 3L,
            kind = DanmakuKind.GIFT,
            holdMillis = 6_000L,
            gift = GiftMeta(sourcePlatform = PlatformId.BILIBILI.key, giftName = "小心心"),
        )

        // 延后 +5s 模式下导出 [10_000, 30_000)：原本 7_000ms 的弹幕与 6_000ms 的礼物必须被捕获并落到切片 2_000ms / 1_000ms
        val slicedDelayed = EditingExportController.sliceDanmakuForQuickClip(
            danmaku = listOf(emoteItem, scItem),
            startMs = 10_000L,
            endMs = 30_000L,
            includeNormal = true,
            includeSuperChat = false,
            offsetMillis = 5_000L,
        )
        assertEquals(1, slicedDelayed.size)
        assertEquals(2_000L, slicedDelayed.single().atMillis)

        val slicedGifts = GiftBannerLogic.sliceBannersForClip(
            items = listOf(giftItem),
            clipStartMs = 10_000L,
            clipEndMs = 30_000L,
            sessionPlatform = PlatformId.BILIBILI,
            offsetMillis = 5_000L,
        )
        assertEquals(1, slicedGifts.size)
        assertEquals(1_000L, slicedGifts.single().atMillis)
        assertEquals(6_000L, slicedGifts.single().holdMillis)

        // 提前 -5s 模式下导出 [10_000, 22_000)：原本 25_000ms 的 SC 必须被提前捕获，占据切片尾部 [10_000..12_000)
        val slicedEarlySc = EditingExportController.sliceDanmakuForQuickClip(
            danmaku = listOf(scItem),
            startMs = 10_000L,
            endMs = 22_000L,
            includeNormal = false,
            includeSuperChat = true,
            offsetMillis = -5_000L,
        )
        assertEquals(1, slicedEarlySc.size)
        assertEquals(10_000L, slicedEarlySc.single().atMillis)
        assertEquals(2_000L, slicedEarlySc.single().holdMillis)

        // 渲染阶段不再携带已消费的 offsetMillis（offsetMillis = 0L），验证无二次平移
        val img = solidEmote(0xFF00FF00.toInt())
        try {
            DanmakuOverlayRenderer(
                videoWidth = 640,
                videoHeight = 360,
                items = slicedDelayed + slicedGifts,
                emoteImages = mapOf(url to img),
                style = DanmakuStyleConfig(offsetMillis = 0L),
                includeNormal = true,
                includeSuperChat = false,
                includeGiftBanners = true,
                sessionPlatform = PlatformId.BILIBILI,
            ).use { renderer ->
                assertFalse("t=500ms 时礼物与弹幕尚未到场", renderer.renderFrame(500L))
                assertTrue("t=1_500ms 时礼物横幅应准时入场", renderer.renderFrame(1_500L))
                assertTrue("t=2_500ms 时滚动弹幕应已在画面中", renderer.renderFrame(2_500L))
            }
        } finally {
            img.close()
        }
    }

    @Test
    fun `shiftTimestampsForDensity 与 densityBuckets 随 offsetMillis 同步左右移动并丢弃出界波峰`() {
        val raw = listOf(1_000L, 1_500L, 10_500L, 10_700L, 10_900L, 19_000L)
        val total = 20_000L

        assertEquals(raw, shiftTimestampsForDensity(raw, total, 0L))

        // 提前 -5s：1_000 / 1_500 移出 <0 被丢弃（不堆在第 0 桶），10.5s..10.9s 波峰左移至 5.5s..5.9s 桶，19_000 左移至 14_000
        val shiftedEarly = shiftTimestampsForDensity(raw, total, -5_000L)
        assertEquals(listOf(5_500L, 5_700L, 5_900L, 14_000L), shiftedEarly)
        val bucketsEarly = densityBuckets(shiftedEarly, total, targetBucketCount = 10)
        assertEquals(0, bucketsEarly[0].count)
        assertEquals(5_500L / 2_000L, bucketsEarly.indexOfFirst { it.ratio == 1f }.toLong())

        // 延后 +5s：19_000 移出 >20_000 被丢弃（不堆在末尾桶），波峰右移至 15.5s..15.9s 桶
        val shiftedLate = shiftTimestampsForDensity(raw, total, 5_000L)
        assertEquals(listOf(6_000L, 6_500L, 15_500L, 15_700L, 15_900L), shiftedLate)
        val bucketsLate = densityBuckets(shiftedLate, total, targetBucketCount = 10)
        assertEquals(0, bucketsLate.last().count)
        assertEquals(15_500L / 2_000L, bucketsLate.indexOfFirst { it.ratio == 1f }.toLong())
    }

    @Test
    fun `GiftMarkers shiftMarkers 随 offsetMillis 平移打点时刻并丢弃越界打点`() {
        val total = 60_000L
        val items = listOf(
            DanmakuItem(
                atMillis = 2_000L,
                text = "开场醒目留言",
                user = "u1",
                uid = 1L,
                kind = DanmakuKind.SUPER_CHAT,
                price = 50,
            ),
            DanmakuItem(
                atMillis = 30_000L,
                text = "中段醒目留言",
                user = "u2",
                uid = 2L,
                kind = DanmakuKind.SUPER_CHAT,
                price = 100,
            ),
        )
        val rawMarkers = GiftMarkers.extractMarkers(items, durationMillis = total, sessionPlatform = PlatformId.BILIBILI)
        assertEquals(2, rawMarkers.size)
        assertEquals(rawMarkers, GiftMarkers.shiftMarkers(rawMarkers, total, 0L))

        // 提前 -5s：开场 2_000ms 移出 <0 被淘汰，中段 30_000ms 左移到 25_000ms，切片区间跟着左移至 [15_000..45_000]
        val shiftedEarly = GiftMarkers.shiftMarkers(rawMarkers, total, -5_000L)
        assertEquals(1, shiftedEarly.size)
        assertEquals(25_000L, shiftedEarly.single().atMillis)
        assertEquals(15_000L, shiftedEarly.single().clipStartMs)
        assertEquals(45_000L, shiftedEarly.single().clipEndMs)

        // 延后 +5s：两个打点均右移 +5_000ms
        val shiftedLate = GiftMarkers.shiftMarkers(rawMarkers, total, 5_000L)
        assertEquals(listOf(7_000L, 35_000L), shiftedLate.map { it.atMillis })
        assertEquals(0L to 27_000L, shiftedLate[0].clipStartMs to shiftedLate[0].clipEndMs)
        assertEquals(25_000L to 55_000L, shiftedLate[1].clipStartMs to shiftedLate[1].clipEndMs)
    }
}
