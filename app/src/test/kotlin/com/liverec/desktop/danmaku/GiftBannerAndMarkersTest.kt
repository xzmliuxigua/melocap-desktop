package com.liverec.desktop.danmaku
import com.liverec.desktop.danmaku.tierColorsFor

import androidx.compose.ui.graphics.toArgb
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.RecordingStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GiftBannerAndMarkersTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `五档配色按金额和上舰等级选色且 Compose 与 Skia 完全一致`() {
        val royal = GiftBannerLogic.tierColorsFor(1000.0, 0)
        val captain = GiftBannerLogic.tierColorsFor(198.0, 0)
        val gold = GiftBannerLogic.tierColorsFor(50.0, 0)
        val paid = GiftBannerLogic.tierColorsFor(0.001, 0)
        val free = GiftBannerLogic.tierColorsFor(0.0, 0)
        val tiers = listOf(royal, captain, gold, paid, free)
        assertEquals(5, tiers.map { it.containerBgArgb }.distinct().size)
        for (tier in tiers) {
            assertEquals(tier.containerBgArgb, tier.containerBg.toArgb())
            assertEquals(tier.accentBgArgb, tier.accentBg.toArgb())
            assertEquals(tier.borderArgb, tier.border.toArgb())
        }
        assertTrue(free.containerBg.alpha > 0f && free.containerBg.alpha < 1f)
        assertEquals(royal, GiftBannerLogic.tierColorsFor(0.0, 1))
        assertEquals(royal, GiftBannerLogic.tierColorsFor(0.0, 2))
        assertEquals(captain, GiftBannerLogic.tierColorsFor(0.0, 3))
        assertEquals(captain, GiftBannerLogic.tierColorsFor(999.999, 0))
        assertEquals(gold, GiftBannerLogic.tierColorsFor(197.999, 0))
        assertEquals(paid, GiftBannerLogic.tierColorsFor(49.999, 0))
        assertEquals(free, GiftBannerLogic.tierColorsFor(1.0, 0, isSilver = true))
    }

    @Test
    fun `停留时长使用最高命中档位`() {
        assertEquals(5_000L, GiftBannerLogic.holdMillisFor(0.0, 0))
        assertEquals(5_000L, GiftBannerLogic.holdMillisFor(49.999, 0))
        assertEquals(7_000L, GiftBannerLogic.holdMillisFor(50.0, 0))
        assertEquals(7_000L, GiftBannerLogic.holdMillisFor(197.999, 0))
        assertEquals(10_000L, GiftBannerLogic.holdMillisFor(198.0, 0))
        assertEquals(12_000L, GiftBannerLogic.holdMillisFor(1000.0, 0))
        assertEquals(12_000L, GiftBannerLogic.holdMillisFor(1000.0, 3))
        assertEquals(12_000L, GiftBannerLogic.holdMillisFor(0.0, 1))
        assertEquals(12_000L, GiftBannerLogic.holdMillisFor(0.0, 2))
        assertEquals(10_000L, GiftBannerLogic.holdMillisFor(0.0, 3))
    }

    @Test
    fun `礼物金额保留亚元且无价格的上舰不显示虚构金额`() {
        assertEquals("¥100", GiftBannerLogic.formatYuan(100.0))
        assertEquals("¥0.1", GiftBannerLogic.formatYuan(0.1))
        assertEquals("¥5.2", GiftBannerLogic.formatYuan(5.2))
        assertEquals("¥0.001", GiftBannerLogic.formatYuan(0.001))
        assertEquals("免费", GiftBannerLogic.formatYuan(0.0, isSilver = true))
        assertEquals("", GiftBannerLogic.formatYuan(0.0, guardLevel = 3))
        assertEquals(listOf("总督", "提督", "舰长", null), listOf(1, 2, 3, 4).map(GiftBannerLogic::guardLabel))
    }

    @Test
    fun `有标识的连击跨其他礼物聚合并按累计价续时`() {
        val first = giftEvent(1_000L, 29_999, count = 2, comboId = "a")
        val unrelated = giftEvent(2_000L, 3_000, comboId = "b")
        val update = giftEvent(5_000L, 20_001, comboId = "a", icon = FLOWER_ICON, blindBox = "惊喜盒")
        val nextUpdate = giftEvent(9_000L, 100, comboId = "a")
        val tooLate = giftEvent(13_001L, 1_000, comboId = "a")
        val banners = GiftBannerLogic.buildBanners(listOf(nextUpdate, unrelated, tooLate, first, update))
        assertEquals(listOf(1_000L, 2_000L, 13_001L), banners.map { it.startMillis })
        assertEquals(3, banners.map { it.key }.distinct().size)
        val combo = banners.first()
        assertEquals(9_000L, combo.lastUpdateMillis)
        assertEquals(16_000L, combo.endMillis)
        assertEquals(4, combo.count)
        assertEquals(50_100L, combo.totalCoin)
        assertEquals(50.1, combo.priceYuan, 0.0)
        assertEquals(FLOWER_ICON, combo.iconUrl)
        assertEquals("惊喜盒", combo.blindBoxName)
        assertEquals(PlatformId.BILIBILI, combo.sourcePlatform)
    }

    @Test
    fun `无标识只聚合同人同礼物且不复活恰好过期的横幅`() {
        val events = listOf(
            giftEvent(0L, 100, uid = 10L).copy(holdMillis = 3_000L),
            giftEvent(500L, 100, uid = 20L),
            giftEvent(800L, 100, uid = 10L, giftId = 123),
            giftEvent(3_000L, 100, uid = 10L, comboId = " "),
            giftEvent(3_500L, 200, uid = 10L, name = "小花改名"),
        )
        val banners = GiftBannerLogic.buildBanners(events)
        assertEquals(listOf(0L, 500L, 800L, 3_000L), banners.map { it.startMillis })
        assertEquals(listOf(1, 1, 1, 2), banners.map { it.count })
        assertEquals(300L, banners.last().totalCoin)
    }

    @Test
    fun `旧记录解析礼物数量价格和大航海等级且大航海不做连击`() {
        val oldGift = DanmakuItem(0L, "烟花 ×3", "观众", 10L, kind = DanmakuKind.GIFT, price = 12)
        val again = oldGift.copy(atMillis = 1_000L, text = "烟花 ×2", price = 6)
        val member = DanmakuItem(1_000L, "舰长 ×2月", "观众", 10L, kind = DanmakuKind.MEMBER, medalLevel = 3)
        val banners = GiftBannerLogic.buildBanners(listOf(oldGift, again, member, member.copy(uid = 20L)))
        assertEquals(listOf(DanmakuKind.GIFT, DanmakuKind.MEMBER, DanmakuKind.MEMBER), banners.map { it.kind })
        assertEquals("烟花", banners.first().giftName)
        assertEquals(5, banners.first().count)
        assertEquals(18_000L, banners.first().totalCoin)
        for (banner in banners.drop(1)) {
            assertEquals("舰长", banner.giftName)
            assertEquals(2, banner.count)
            assertEquals(3, banner.guardLevel)
            assertEquals(11_000L, banner.endMillis)
        }
    }

    @Test
    fun `活跃横幅最多四条且同时间按输入顺序保留新礼物`() {
        val gifts = listOf(0L, 100L, 100L, 100L, 400L, 500L)
            .mapIndexed { index, time -> giftEvent(time, 100, uid = index.toLong() + 1) }
        val banners = GiftBannerLogic.buildBanners(gifts)
        val active = GiftBannerLogic.activeBanners(banners, nowMillis = 500L)
        assertEquals(listOf(3L, 4L, 5L, 6L), active.map { it.entry.uid })
        assertTrue(GiftBannerLogic.activeBanners(banners, nowMillis = 500L, maxCount = 0).isEmpty())
    }

    @Test
    fun `横幅进退进度线性且结束时不再活跃`() {
        val banners = GiftBannerLogic.buildBanners(listOf(giftEvent(1_000L, 100)))
        assertTrue(GiftBannerLogic.activeBanners(banners, nowMillis = 999L).isEmpty())
        val entering = GiftBannerLogic.activeBanners(banners, nowMillis = 1_130L).single()
        assertEquals(0.5f, entering.enterProgress, 0.0f)
        assertEquals(0f, entering.exitProgress, 0.0f)
        val exiting = GiftBannerLogic.activeBanners(banners, nowMillis = 5_840L).single()
        assertEquals(1f, exiting.enterProgress, 0.0f)
        assertEquals(0.5f, exiting.exitProgress, 0.0f)
        assertTrue(GiftBannerLogic.activeBanners(banners, nowMillis = 6_000L).isEmpty())
    }

    @Test
    fun `切片保留有交集的横幅并按切片起终点裁剪停留时间`() {
        val expired = giftEvent(1_000L, 100, uid = 1L)
        val carryIn = giftEvent(5_000L, 100, uid = 2L)
        val guard = DanmakuItem(9_000L, "舰长", "观众", 3L, kind = DanmakuKind.MEMBER, medalLevel = 3)
        val outside = giftEvent(11_000L, 100, uid = 4L)
        val chat = DanmakuItem(7_000L, "聊天", "观众", 5L)
        val events = listOf(outside, chat, guard, carryIn, expired)
        val sliced = GiftBannerLogic.sliceBannersForClip(events, 6_000L, 11_000L)
        assertEquals(listOf(carryIn.copy(atMillis = 0L, holdMillis = 4_000L),
            guard.copy(atMillis = 3_000L, holdMillis = 2_000L)), sliced)
        assertEquals(listOf(4_000L, 5_000L), GiftBannerLogic.buildBanners(sliced).map { it.endMillis })
        assertTrue(GiftBannerLogic.sliceBannersForClip(events, 6_000L, 6_000L).isEmpty())
    }

    @Test
    fun `切片开头仍在连击续时内时保留原连击金额但不越过切片尾`() {
        val first = giftEvent(0L, 149_999, comboId = "combo")
        val next = giftEvent(3_000L, 50_001, comboId = "combo")
        val sliced = GiftBannerLogic.sliceBannersForClip(listOf(first, next), 11_000L, 12_500L)
        val banner = GiftBannerLogic.buildBanners(sliced).single()
        assertEquals(0L, banner.startMillis)
        assertEquals(1_500L, banner.endMillis)
        assertEquals(2, banner.count)
        assertEquals(200.0, banner.priceYuan, 0.0)
    }

    @Test
    fun `图标只提取符合横幅来源的非空地址且稳定去重`() {
        val events = listOf(
            giftEvent(0L, 100, icon = FLOWER_ICON),
            giftEvent(1_000L, 100, icon = FLOWER_ICON),
            giftEvent(2_000L, 100, icon = " "),
            giftEvent(3_000L, 10_000, icon = "https://example.invalid/gift.png", source = "douyu"),
            giftEvent(4_000L, 198_000, icon = GUARD_ICON).copy(kind = DanmakuKind.MEMBER),
        )
        assertEquals(listOf(FLOWER_ICON, GUARD_ICON), GiftBannerLogic.iconUrlsOf(events, PlatformId.BILIBILI))
    }

    @Test
    fun `礼物先合并连击再按十元门槛打点`() {
        for (comboId in listOf("combo", null)) {
            val events = List(10) { index ->
                giftEvent(10_000L + index * 1_000L, 1_000, comboId = comboId, icon = FLOWER_ICON)
            }
            val marker = GiftMarkers.extractMarkers(events, durationMillis = 100_000L).single()
            assertEquals(10_000L, marker.atMillis)
            assertEquals(19_000L, marker.endMillis)
            assertEquals(0L, marker.clipStartMs)
            assertEquals(39_000L, marker.clipEndMs)
            assertEquals(10.0, marker.totalYuan, 0.0)
            assertEquals(10, marker.eventCount)
            assertEquals(DanmakuKind.GIFT, marker.primaryKind)
            assertEquals(FLOWER_ICON, marker.iconUrl)
            assertTrue(marker.title.contains("小花"))
            val justBelow = events.dropLast(1) + giftEvent(19_000L, 999, comboId = comboId)
            assertTrue(GiftMarkers.extractMarkers(justBelow, 100_000L).isEmpty())
        }
    }

    @Test
    fun `八秒内连续候选合为波峰且选择金额最高的代表事件`() {
        val gift = giftEvent(1_000L, 12_000, icon = FLOWER_ICON)
        val sc = DanmakuItem(9_000L, "精彩！", "醒目观众", 20L, kind = DanmakuKind.SUPER_CHAT, price = 30)
        val smallSc = sc.copy(atMillis = 12_000L, price = 9)
        val guard = DanmakuItem(17_000L, "舰长", "观众", 30L, kind = DanmakuKind.MEMBER, medalLevel = 3)
        val later = giftEvent(25_001L, 10_000)
        val markers = GiftMarkers.extractMarkers(listOf(guard, later, smallSc, sc, gift), durationMillis = 60_000L)
        assertEquals(listOf(1_000L, 25_001L), markers.map { it.atMillis })
        val wave = markers.first()
        assertEquals(17_000L, wave.endMillis)
        assertEquals(37_000L, wave.clipEndMs)
        assertEquals(42.0, wave.totalYuan, 0.0)
        assertEquals(3, wave.eventCount)
        assertTrue(wave.hasMember)
        assertTrue(wave.hasSuperChat)
        assertEquals(DanmakuKind.SUPER_CHAT, wave.primaryKind)
        assertTrue(wave.title.contains("醒目观众"))
        assertTrue(wave.subtitle.contains("¥42"))
        assertTrue(wave.subtitle.contains("3"))
        assertNull(wave.iconUrl)
    }

    @Test
    fun `金额未知的大航海必上榜但其他平台礼物不入榜`() {
        val guard = DanmakuItem(0L, "舰长", "观众", 1L, kind = DanmakuKind.MEMBER, medalLevel = 3)
        val foreignGift = giftEvent(1_000L, 10_000_000, source = "douyu")
        val marker = GiftMarkers.extractMarkers(listOf(guard, foreignGift), 60_000L, PlatformId.BILIBILI,
            minPriceRmb = 1_000).single()
        assertEquals(1, marker.eventCount)
        assertEquals(0.0, marker.totalYuan, 0.0)
        assertEquals(DanmakuKind.MEMBER, marker.primaryKind)
        assertTrue(marker.hasMember)
        assertTrue(marker.title.contains("舰长"))
    }

    @Test
    fun `切片推荐区间首尾夹紧并保护已知或未知的极短时长`() {
        assertEquals(0L to 22_000L, GiftMarkers.clampClipRange(500L, 2_000L, 60_000L))
        assertEquals(49_900L to 60_000L, GiftMarkers.clampClipRange(59_900L, 61_000L, 60_000L))
        assertEquals(0L to 1_000L, GiftMarkers.clampClipRange(0L, 200L, 10_000L, 0L, 0L))
        assertEquals(9_000L to 10_000L, GiftMarkers.clampClipRange(9_800L, 9_950L, 10_000L, 0L, 0L))
        assertEquals(0L to 650L, GiftMarkers.clampClipRange(600L, 630L, 650L, 0L, 0L))
        assertEquals(0L to 1_000L, GiftMarkers.clampClipRange(-5_000L, -5_000L, 0L, 0L, 0L))
        assertEquals(Long.MAX_VALUE - 1_000L to Long.MAX_VALUE,
            GiftMarkers.clampClipRange(Long.MAX_VALUE, Long.MAX_VALUE, -1L, 0L, 50L))
    }

    @Test
    fun `汇总按原始事件计数并以金瓜子精度累计付费金额`() {
        val free = giftEvent(0L, 100_000, coinType = "silver").copy(price = 9)
        val old = DanmakuItem(1L, "烟花 ×3", "观众", 1L, kind = DanmakuKind.GIFT, price = 2)
        val guard = giftEvent(4L, 198_125, name = "舰长", count = 2).copy(kind = DanmakuKind.MEMBER)
        val sc = DanmakuItem(5L, "醒目留言", "观众", 1L, kind = DanmakuKind.SUPER_CHAT, price = 30)
        val summary = GiftMarkers.summarize(listOf(
            free, old, giftEvent(2L, 100), giftEvent(3L, 200), guard, sc, sc.copy(atMillis = 6L, price = 50),
            giftEvent(7L, 50_000, source = "douyu"), old.copy(kind = DanmakuKind.CHAT, price = 100),
        ), PlatformId.BILIBILI)
        assertEquals(4, summary.giftEventCount)
        assertEquals(2.3, summary.paidGiftYuan, 0.0)
        assertEquals(1, summary.memberCount)
        assertEquals(198.125, summary.memberYuan, 0.0)
        assertEquals(2, summary.superChatCount)
        assertEquals(80.0, summary.superChatYuan, 0.0)
        assertEquals(280.425, summary.totalPaidYuan, 0.0)
        assertTrue(GiftMarkers.summarize(listOf(free)).hasAny)
        assertFalse(GiftMarkers.summarize(emptyList()).hasAny)
    }

    @Test
    fun `硬压制成片按文件名识别且不区分大小写`() {
        assertTrue(RecordingStorage.isBurnedVideo(File("SESSION.DANMAKU.MP4")))
        assertFalse(RecordingStorage.isBurnedVideo(File("session.mp4")))
        assertFalse(RecordingStorage.isBurnedVideo(File("session.danmaku.mp4.part")))
    }

    @Test
    fun `干净成片优先非空 MP4 其次 MKV 且不选硬压制产物`() {
        val dir = temp.newFolder()
        val burned = File(dir, "session.danmaku.mp4").apply { writeText("硬压制") }
        assertNull(RecordingStorage.cleanVideoIn(dir))
        val plain = File(dir, "session.mp4").apply { writeText("") }
        val mkv = File(dir, "session.mkv").apply { writeText("软轨") }
        assertEquals(mkv, RecordingStorage.cleanVideoIn(dir))
        plain.writeText("未压制")
        assertEquals(plain, RecordingStorage.cleanVideoIn(dir))
        assertEquals(burned, RecordingStorage.bestVideoIn(dir))
    }

    private fun giftEvent(
        millis: Long,
        coin: Int,
        uid: Long = 1L,
        giftId: Int = 7,
        name: String = "小花",
        count: Int = 1,
        comboId: String? = null,
        icon: String? = null,
        blindBox: String? = null,
        coinType: String = "gold",
        source: String = "bilibili",
    ): DanmakuItem = DanmakuItem(
        atMillis = millis,
        text = name,
        user = "观众$uid",
        uid = uid,
        kind = DanmakuKind.GIFT,
        gift = GiftMeta(sourcePlatform = source, giftId = giftId, giftName = name, count = count,
            coinType = coinType, totalCoin = coin, comboId = comboId, iconUrl = icon, blindBoxName = blindBox),
    )

    private companion object {
        const val FLOWER_ICON = "https://i0.hdslb.com/gift.png"
        const val GUARD_ICON = "https://i0.hdslb.com/guard.png"
    }
}
