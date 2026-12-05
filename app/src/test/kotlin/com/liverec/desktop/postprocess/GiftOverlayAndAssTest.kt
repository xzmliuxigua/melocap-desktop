package com.liverec.desktop.postprocess

import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.EmoteSpec
import com.liverec.desktop.danmaku.GiftMeta
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.platform.PlatformId
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GiftOverlayAndAssTest {

    @Test
    fun `只有礼物横幅或只有 SC 也需要 Skia，只有普通文本则不需要`() {
        val gift = bilibiliGift()
        val chat = DanmakuItem(1_000L, "普通滚动文字", "观众", 3L)
        assertTrue(DanmakuOverlaySpec(listOf(gift), includeNormal = false, includeGiftBanners = true).shouldUseSkiaOverlay())
        assertTrue(DanmakuOverlaySpec(listOf(superChat()), includeNormal = false, includeSuperChat = true).shouldUseSkiaOverlay())
        assertFalse(DanmakuOverlaySpec(listOf(chat), includeSuperChat = true, includeGiftBanners = true).shouldUseSkiaOverlay())
        // 即使旧礼物记录里带表情，礼物也不应被当成启用滚动表情硬压制的理由。
        val legacyGift = gift.copy(gift = null, price = 0, emotes = mapOf("[礼盒]" to EmoteSpec("https://example.invalid/box.png", "[礼盒]")))
        assertFalse(DanmakuOverlaySpec(listOf(legacyGift), sessionPlatform = PlatformId.BILIBILI).shouldUseSkiaOverlay())
    }

    @Test
    fun `仅礼物横幅也用全高非空帧，离场后回到透明帧`() {
        for ((height, expectedOverlayHeight) in listOf(360 to 360, 361 to 362)) {
            DanmakuOverlayRenderer(
                videoWidth = 640,
                videoHeight = height,
                items = listOf(bilibiliGift()),
                emoteImages = emptyMap(),
                includeNormal = false,
                includeSuperChat = false,
                includeGiftBanners = true,
            ).use { renderer ->
                assertEquals(expectedOverlayHeight, renderer.overlayHeight)
                assertFalse(renderer.renderFrame(0L))
                assertTrue(renderer.renderFrame(2_000L))
                val pixels = renderer.snapshotPixels(2_000L)
                assertTrue(hasAlphaIn(pixels, 640, 320 until 640, (height * 4 / 5) until height))
                assertFalse(renderer.renderFrame(120_000L))
                assertFalse(hasAlphaIn(renderer.snapshotPixels(120_000L), 640, 0 until 640, 0 until expectedOverlayHeight))
            }
        }
    }

    @Test
    fun `右下横幅使用传入的礼物图标且不接管其所有权`() {
        val iconUrl = "https://example.invalid/gift.png"
        val gift = bilibiliGift().let { it.copy(gift = it.gift!!.copy(iconUrl = iconUrl)) }
        val icon = Surface.makeRaster(ImageInfo(8, 8, ColorType.BGRA_8888, ColorAlphaType.PREMUL)).use { surface ->
            surface.canvas.clear(0xFFFF00FF.toInt())
            surface.makeImageSnapshot()
        }
        icon.use {
            val iconPixelIndex = DanmakuOverlayRenderer(
                videoWidth = 640,
                videoHeight = 360,
                items = listOf(gift),
                emoteImages = emptyMap(),
                includeNormal = false,
                style = DanmakuStyleConfig(opacity = 1.0f),
                includeGiftBanners = true,
                giftIconImages = mapOf(iconUrl to icon),
            ).use { renderer ->
                val pixels = renderer.snapshotPixels(2_000L)
                val hasIconColor = (285 until 360).any { y ->
                    (320 until 640).any { x ->
                        val idx = (y * 640 + x) * 4
                        (pixels[idx].toInt() and 0xFF) >= 240 && (pixels[idx + 1].toInt() and 0xFF) <= 15 &&
                            (pixels[idx + 2].toInt() and 0xFF) >= 240 && (pixels[idx + 3].toInt() and 0xFF) >= 240
                    }
                }
                assertTrue("应在右下横幅绘制洋红图标", hasIconColor)
                // 选取图标内部的纯色像素，避免圆角和缩放边缘的抗锯齿影响透明度断言。
                pixels.indices.step(4).first { idx ->
                    (pixels[idx].toInt() and 0xFF) == 255 && (pixels[idx + 1].toInt() and 0xFF) == 0 &&
                        (pixels[idx + 2].toInt() and 0xFF) == 255 && (pixels[idx + 3].toInt() and 0xFF) == 255
                }
            }
            assertFalse("图标必须由调用方关闭", icon.isClosed)

            DanmakuOverlayRenderer(
                videoWidth = 640,
                videoHeight = 360,
                items = listOf(gift),
                emoteImages = emptyMap(),
                includeNormal = false,
                includeGiftBanners = true,
                giftIconImages = mapOf(iconUrl to icon),
            ).use { renderer ->
                assertEquals(0.85f, renderer.appliedStyle.opacity, 0.0001f)
                val pixels = renderer.snapshotPixels(2_000L)
                for (channel in listOf(0, 2, 3)) {
                    val value = pixels[iconPixelIndex + channel].toInt() and 0xFF
                    assertTrue("默认透明度下图标通道 $channel 应在 180..230，实际为 $value", value in 180..230)
                    // 双重乘 alpha 约为 184，也在上述区间内，因此还需检查单次缩放值。
                    assertEquals("图标通道 $channel 应只应用一次默认透明度", 255.0 * 0.85, value.toDouble(), 1.0)
                }
                assertTrue("默认透明度下图标绿色通道仍应接近 0", (pixels[iconPixelIndex + 1].toInt() and 0xFF) <= 15)
            }
            assertFalse("图标必须由调用方关闭", icon.isClosed)
        }
    }

    @Test
    fun `关横幅不会让 B 站礼物改走滚动轨`() {
        val gift = bilibiliGift()
        DanmakuOverlayRenderer(
            videoWidth = 640,
            videoHeight = 360,
            items = listOf(gift, gift.copy(gift = null, price = 0)),
            emoteImages = emptyMap(),
            includeNormal = true,
            includeGiftBanners = false,
            sessionPlatform = PlatformId.BILIBILI,
        ).use { renderer ->
            assertFalse(renderer.renderFrame(3_500L))
        }
    }

    @Test
    fun `斗鱼未知价礼物仍绘制在顶部滚动轨`() {
        val douyuGift = DanmakuItem(1_000L, "斗鱼送礼", "斗鱼观众", 8L, kind = DanmakuKind.GIFT, price = -1)
        DanmakuOverlayRenderer(
            videoWidth = 640,
            videoHeight = 360,
            items = listOf(douyuGift),
            emoteImages = emptyMap(),
            includeNormal = true,
            includeGiftBanners = false,
            sessionPlatform = PlatformId.DOUYU,
        ).use { renderer ->
            assertTrue(renderer.overlayHeight < 360)
            assertTrue(renderer.renderFrame(3_500L))
            assertTrue(hasAlphaIn(renderer.snapshotPixels(3_500L), 640, 0 until 640, 0 until renderer.overlayHeight))
        }
    }

    @Test
    fun `竖屏时 SC 与礼物横幅各画在底部一侧，中间保持透明`() {
        val height = 1_280
        // 240 宽能捕获旧版 SC 最小缩放时卡片过宽的问题。
        for (width in listOf(720, 240)) {
            DanmakuOverlayRenderer(
                videoWidth = width,
                videoHeight = height,
                items = listOf(superChat(), bilibiliGift()),
                emoteImages = emptyMap(),
                includeNormal = false,
                includeSuperChat = true,
                includeGiftBanners = true,
            ).use { renderer ->
                val pixels = renderer.snapshotPixels(2_000L)
                val bottomRows = (height * 4 / 5) until height
                // 每区从 2.5% 边距向内最多占 38%，容许 1px 光栅化边缘。
                val leftEnd = (width * 405 + 999) / 1_000
                val rightStart = width * 595 / 1_000
                assertTrue("宽 $width 的左下角必须有 SC", hasAlphaIn(pixels, width, 0 until leftEnd, bottomRows))
                assertTrue("宽 $width 的右下角必须有礼物", hasAlphaIn(pixels, width, rightStart until width, bottomRows))
                assertFalse("宽 $width 的中间区域不能被覆盖", hasAlphaIn(pixels, width, leftEnd until rightStart, 0 until height))
            }
        }
    }

    @Test
    fun `ASS 三层任意组合独立生效且 B 站礼物不会滚动`() {
        val chat = DanmakuItem(1_000L, "普通滚动文字", "观众", 3L)
        val items = listOf(chat, superChat(), bilibiliGift())
        for (normal in listOf(false, true)) {
            for (sc in listOf(false, true)) {
                for (gift in listOf(false, true)) {
                    val events = DanmakuExport.toCombinedAss(
                        items, 720, 1_280,
                        includeNormal = normal, includeSuperChat = sc, includeGiftBanners = gift,
                    ).lineSequence().filter { it.startsWith("Dialogue: ") }.toList()
                    val combo = "开关：滚动=$normal，SC=$sc，礼物=$gift"
                    assertEquals(combo, normal, events.any { "\\move(" in it && "普通滚动文字" in it })
                    assertEquals(combo, sc, events.any { "付费留言正文" in it })
                    assertEquals(combo, gift, events.any { "星光棒 ×2" in it })
                    assertEquals(combo, gift, events.any { "送礼观众" in it && "好运盲盒" in it })
                    assertEquals(combo, gift, events.any { "¥198" in it })
                    assertFalse(combo, events.any { "\\move(" in it && "本条送礼不能滚动" in it })
                    if (!normal && !sc && !gift) assertTrue(events.isEmpty())
                }
            }
        }
    }

    @Test
    fun `ASS 上舰横幅保留等级但不为未知金额标价`() {
        val guard = DanmakuItem(
            1_000L, "原始上舰事件", "上舰观众", 9L, kind = DanmakuKind.MEMBER, price = -1,
            gift = GiftMeta(sourcePlatform = "bilibili", giftName = "大航海续费", guardLevel = 3),
        )
        val events = DanmakuExport.toCombinedAss(listOf(guard), 720, 1_280, includeGiftBanners = true)
            .lineSequence().filter { it.startsWith("Dialogue: ") }.toList()
        assertTrue(events.any { "上舰观众" in it && "舰长" in it })
        assertTrue(events.any { "大航海续费 ×1" in it })
        assertFalse(events.any { "\\move(" in it || "¥" in it })
    }

    @Test
    fun `ASS 超窄画面中的两侧色块守住宽度上限且礼物至多四条`() {
        val gifts = (1..5).map { i -> bilibiliGift().copy(user = "送礼$i", uid = 10L + i) }
        val events = DanmakuExport.toCombinedAss(
            gifts + superChat(), 240, 1_280, includeNormal = false, includeGiftBanners = true,
        ).lineSequence().filter { it.startsWith("Dialogue: ") }.toList()
        val firstSlice = events.filter { ",0:00:01.00," in it }
        assertEquals(4, firstSlice.count { "星光棒 ×2" in it })

        val rectangles = firstSlice.mapNotNull { line ->
            val path = line.substringAfter("\\p1}", "").substringBefore("{\\p0}")
            if (path.isEmpty()) return@mapNotNull null
            val xs = Regex("-?\\d+").findAll(path).map { it.value.toInt() }.filterIndexed { i, _ -> i % 2 == 0 }.toList()
            xs.min() to xs.max()
        }
        assertTrue(rectangles.any { (left, right) -> left < right && right <= 120 })
        assertTrue(rectangles.any { (left, right) -> left < right && left >= 120 })
        for ((left, right) in rectangles) {
            assertTrue("色块越过左右预留区域：$left..$right", right <= 97 || left >= 143)
            assertTrue("色块宽度超过画面 38%：$left..$right", right - left <= 91)
        }
    }

    @Test
    fun `ASS 醒目留言同步 6 档网页版配色与电池文案并兼容零元兜底`() {
        val tiers = listOf(
            0 to "300电池",
            30 to "300电池",
            50 to "500电池",
            100 to "1000电池",
            500 to "5000电池",
            1000 to "10000电池",
            2000 to "20000电池",
        )
        tiers.forEach { (price, expectedBattery) ->
            val sc = DanmakuItem(
                atMillis = 1_000L,
                text = "档位_${price}_正文",
                user = "用户_$price",
                uid = 100L + price,
                kind = DanmakuKind.SUPER_CHAT,
                price = price,
                holdMillis = 10_000L,
            )
            val ass = DanmakuExport.toCombinedAss(
                items = listOf(sc),
                width = 1280,
                height = 720,
                includeNormal = false,
                includeSuperChat = true,
            )
            assertTrue("price=$price 应输出 $expectedBattery", ass.contains(expectedBattery))
            assertFalse("price=$price 不应再输出旧 ¥ 价格", ass.contains("¥"))
        }

        val sc50 = DanmakuExport.toCombinedAss(
            items = listOf(superChat()),
            width = 1280,
            height = 720,
            includeNormal = false,
            includeSuperChat = true,
        )
        // 50 元浅色顶栏 #DBFFFD (BGR: FDFFDB) 与深色底框/描边 #427D9E (BGR: 9E7D42) 及深灰青用户名 #5F6867 (BGR: 67685F)
        assertTrue("50 元 ASS 应包含顶栏色 &HFDFFDB&", sc50.contains("\\1c&HFDFFDB&"))
        assertTrue("50 元 ASS 应包含底框与边框色 &H9E7D42&", sc50.contains("\\1c&H9E7D42&"))
        assertTrue("50 元 ASS 应包含暗色用户名 &H67685F&", sc50.contains("\\c&H67685F&"))
        assertTrue("50 元 ASS 应包含深黑电池数 &H1A1A1A&", sc50.contains("\\c&H1A1A1A&"))
    }

    private fun bilibiliGift() = DanmakuItem(
        atMillis = 1_000L,
        text = "本条送礼不能滚动",
        user = "送礼观众",
        uid = 1L,
        kind = DanmakuKind.GIFT,
        price = 198,
        gift = GiftMeta(
            sourcePlatform = "bilibili", giftId = 42, giftName = "星光棒",
            count = 2, coinType = "gold", totalCoin = 198_000, blindBoxName = "好运盲盒",
        ),
    )

    private fun superChat() = DanmakuItem(
        atMillis = 1_000L, text = "付费留言正文", user = "付费观众", uid = 2L,
        kind = DanmakuKind.SUPER_CHAT, price = 50, holdMillis = 10_000L,
    )

    private fun hasAlphaIn(bgra: ByteArray, width: Int, columns: IntRange, rows: IntRange): Boolean {
        for (y in rows) {
            for (x in columns) {
                if (bgra[(y * width + x) * 4 + 3] != 0.toByte()) return true
            }
        }
        return false
    }
}
