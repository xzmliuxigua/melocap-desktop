package com.liverec.desktop.danmaku

import com.liverec.desktop.data.ConfigCodec
import com.liverec.desktop.data.ConfigTransfer
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.MonitorStore
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.editing.ExportSlice
import com.liverec.desktop.editing.exportSyncedDanmakuAss
import com.liverec.desktop.editing.projectSliceDanmakuItems
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.postprocess.DanmakuBurnWorker
import com.liverec.desktop.postprocess.DanmakuOverlayRenderer
import com.liverec.desktop.postprocess.DanmakuOverlaySpec
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.recorder.SegmentSpan
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Locale
import kotlin.math.abs

class DanmakuFilterAndStyleParityTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun item(
        atMillis: Long,
        text: String,
        user: String = "观众A",
        uid: Long = 1001L,
        kind: DanmakuKind = DanmakuKind.CHAT,
        price: Int = 0,
        emotes: Map<String, EmoteSpec> = emptyMap(),
        holdMillis: Long = 0L,
    ) = DanmakuItem(
        atMillis = atMillis,
        text = text,
        user = user,
        uid = uid,
        kind = kind,
        price = price,
        emotes = emotes,
        holdMillis = holdMillis,
    )

    // ------------------------------------------------------------------ 样式模型与比例公式一致性

    @Test
    fun `DanmakuStyleConfig sanitized clamps out-of-range and non-finite values`() {
        val raw = DanmakuStyleConfig(
            fontScale = 5.0f,
            opacity = 0.01f,
            areaRatio = 3.0f,
            speedFactor = 0.1f,
            showNormal = false,
            showSuperChat = true,
        ).sanitized()
        assertEquals(DanmakuStyleConfig.MAX_FONT_SCALE, raw.fontScale, 0.0001f)
        assertEquals(DanmakuStyleConfig.MIN_OPACITY, raw.opacity, 0.0001f)
        assertEquals(DanmakuStyleConfig.MAX_AREA_RATIO, raw.areaRatio, 0.0001f)
        assertEquals(DanmakuStyleConfig.MIN_SPEED_FACTOR, raw.speedFactor, 0.0001f)
        assertFalse(raw.showNormal)
        assertTrue(raw.showSuperChat)

        val nonFinite = DanmakuStyleConfig(
            fontScale = Float.NaN,
            opacity = Float.POSITIVE_INFINITY,
            areaRatio = Float.NEGATIVE_INFINITY,
            speedFactor = Float.NaN,
        ).sanitized()
        assertEquals(DanmakuStyleConfig.DEFAULT_FONT_SCALE, nonFinite.fontScale, 0.0001f)
        assertEquals(DanmakuStyleConfig.DEFAULT_OPACITY, nonFinite.opacity, 0.0001f)
        assertEquals(DanmakuStyleConfig.DEFAULT_AREA_RATIO, nonFinite.areaRatio, 0.0001f)
        assertEquals(DanmakuStyleConfig.DEFAULT_SPEED_FACTOR, nonFinite.speedFactor, 0.0001f)
    }

    @Test
    fun `DanmakuLayout fontSizeFor, laneCountFor and superChatMetricsFor keep exact ratio across preview and burn resolutions`() {
        val heights = listOf(260f, 360f, 540f, 720f, 1080f, 1440f, 2160f)
        val scales = listOf(0.6f, 1.0f, 1.4f, 1.8f)

        for (fontScale in scales) {
            val expectedRatio = fontScale / 32f
            for (h in heights) {
                val fontSize = DanmakuLayout.fontSizeFor(h, fontScale)
                assertEquals(
                    "高度 $h 倍率 $fontScale 的字号占比应与 1080p 严格一致",
                    expectedRatio,
                    fontSize / h,
                    1e-5f,
                )
            }
            // 不同分辨率下相同 areaRatio 的轨道数应完全一致，且满屏不越出底边
            for (areaRatio in listOf(0.25f, 0.5f, 0.8f, 1.0f)) {
                val lanes360 = DanmakuLayout.laneCountFor(
                    videoHeightPx = 360f,
                    laneHeightPx = DanmakuLayout.fontSizeFor(360f, fontScale) * DanmakuLayout.LANE_SPACING,
                    areaRatio = areaRatio,
                )
                val lanes1080 = DanmakuLayout.laneCountFor(
                    videoHeightPx = 1080f,
                    laneHeightPx = DanmakuLayout.fontSizeFor(1080f, fontScale) * DanmakuLayout.LANE_SPACING,
                    areaRatio = areaRatio,
                )
                val lanes2160 = DanmakuLayout.laneCountFor(
                    videoHeightPx = 2160f,
                    laneHeightPx = DanmakuLayout.fontSizeFor(2160f, fontScale) * DanmakuLayout.LANE_SPACING,
                    areaRatio = areaRatio,
                )
                assertEquals("360p 与 1080p 轨道数应一致（area=$areaRatio, scale=$fontScale）", lanes1080, lanes360)
                assertEquals("2160p 与 1080p 轨道数应一致（area=$areaRatio, scale=$fontScale）", lanes1080, lanes2160)

                val font1080 = DanmakuLayout.fontSizeFor(1080f, fontScale)
                val laneH1080 = font1080 * DanmakuLayout.LANE_SPACING
                val bottom1080 = DanmakuLayout.topMarginFor(font1080) + lanes1080 * laneH1080
                assertTrue(
                    "满屏大字号下末轨底边不应超出 1080px（actual=$bottom1080）",
                    bottom1080 <= 1080f + 0.5f,
                )
            }
        }

        // SC 卡片尺寸在 640x360 预览与 1920x1080 烧录下保持严格 1:3 比例
        val previewSc = DanmakuLayout.superChatMetricsFor(640f, 360f, fontScale = 1.2f)
        val burnSc = DanmakuLayout.superChatMetricsFor(1920f, 1080f, fontScale = 1.2f)
        assertEquals(burnSc.cardWidth / 1920f, previewSc.cardWidth / 640f, 1e-4f)
        assertEquals(burnSc.fontSizePx / 1080f, previewSc.fontSizePx / 360f, 1e-4f)
        assertEquals(burnSc.headerHeight / 1080f, previewSc.headerHeight / 360f, 1e-4f)
    }

    @Test
    fun `DanmakuLayout travelMillisFor, int fontSizeFor and assAlphaHex compute exact values`() {
        assertEquals(34, DanmakuLayout.fontSizeFor(1080))
        assertEquals(51, DanmakuLayout.fontSizeFor(1080, 1.5f))
        assertEquals(8_000L, DanmakuLayout.travelMillisFor(1.0f))
        assertEquals(5_000L, DanmakuLayout.travelMillisFor(1.6f))
        assertEquals(13_333L, DanmakuLayout.travelMillisFor(0.6f))
        assertEquals(8_000L, DanmakuLayout.travelMillisFor(Float.NaN))
        assertEquals(5_000L, DanmakuLayout.travelMillisFor(9.9f))
        assertEquals(13_333L, DanmakuLayout.travelMillisFor(0.1f))

        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("00", DanmakuLayout.assAlphaHex(1.0f))
            assertEquals("FF", DanmakuLayout.assAlphaHex(0.0f))
            assertEquals("80", DanmakuLayout.assAlphaHex(0.5f))
            assertEquals("26", DanmakuLayout.assAlphaHex(0.85f))
            assertEquals("CC", DanmakuLayout.assAlphaHex(0.2f))
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    // ------------------------------------------------------------------ 统一过滤引擎全覆盖

    @Test
    fun `DanmakuFilter blocks keywords, users by name or UID, and respects kind toggles`() {
        val keywords = DanmakuFilter.parseKeywords("广告，代练\nSPAM, 广告")
        assertEquals(listOf("广告", "代练", "SPAM"), keywords)

        val users = DanmakuFilter.parseUsers("BadUser, 88888\nuid:99999")
        assertEquals(listOf("BadUser", "88888", "uid:99999"), users)

        val items = listOf(
            item(1000L, "正常弹幕", user = "好观众", uid = 100L),
            item(1100L, "这里有 spam 链接", user = "好观众", uid = 101L),
            item(1200L, "找代练加V", user = "好观众", uid = 102L),
            item(1300L, "用户大小写屏蔽", user = "baduser", uid = 103L),
            item(1400L, "UID精准屏蔽", user = "换马甲了", uid = 88888L),
            item(1500L, "uid前缀屏蔽", user = "马甲2", uid = 99999L),
            item(1600L, "礼物消息", user = "老板", uid = 200L, kind = DanmakuKind.GIFT, price = 10),
            item(1700L, "醒目留言", user = "舰长", uid = 201L, kind = DanmakuKind.SUPER_CHAT, price = 50),
            item(1800L, "上舰提醒", user = "舰长", uid = 202L, kind = DanmakuKind.MEMBER),
            item(1900L, "系统其他", user = "sys", uid = 0L, kind = DanmakuKind.OTHER),
        )

        val filtered = DanmakuFilter.apply(
            items,
            DanmakuFilterConfig(
                blockedKeywords = keywords,
                blockedUsers = users + "0", // "0" 不应误伤 uid=0 的匿名弹幕
                collapseDuplicates = false,
                allowChat = true,
                allowGift = false,
                allowSuperChat = true,
                allowMember = false,
                allowOther = true,
            ),
        )
        assertEquals(
            listOf("正常弹幕", "醒目留言", "系统其他"),
            filtered.map { it.text },
        )
    }

    @Test
    fun `DanmakuFilter handles valid regexes and safely ignores malformed, overlong and ReDoS regexes`() {
        val parsed = DanmakuFilter.parseRegexes("^刷屏\\d{2,4}$\n[未闭合\n(a+)+\n" + "x".repeat(200))
        assertEquals(4, parsed.size)

        val invalid = DanmakuFilter.findInvalidRegexes(
            listOf(
                "^刷屏\\d{2,4}$",
                "[未闭合",
                "(a+)+",
                "([a-z]+)*",
                "((a*)b)+",
                "(abc)\\1",
                "a{500}",
                "z".repeat(150),
            ),
        )
        assertFalse("合法正则不应被判为非法", "^刷屏\\d{2,4}$" in invalid)
        assertTrue("未闭合括号正则应被忽略", "[未闭合" in invalid)
        assertTrue("嵌套量词 (a+)+ 应被防 ReDoS 拦截", "(a+)+" in invalid)
        assertTrue("嵌套量词 ([a-z]+)* 应被防 ReDoS 拦截", "([a-z]+)*" in invalid)
        assertTrue("深层嵌套量词 ((a*)b)+ 应被拦截", "((a*)b)+" in invalid)
        assertTrue("反向引用应被拦截", "(abc)\\1" in invalid)
        assertTrue("超大重复次数应被拦截", "a{500}" in invalid)
        assertTrue("超长正则应被忽略", "z".repeat(150) in invalid)

        val items = listOf(
            item(1000L, "刷屏123"),
            item(2000L, "正常弹幕"),
            item(3000L, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa!"), // 触发 ReDoS 恶意样本，不应卡死
        )
        val startNs = System.nanoTime()
        val result = DanmakuFilter.apply(
            items,
            DanmakuFilterConfig(
                blockedRegexes = parsed,
                collapseDuplicates = false,
            ),
        )
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        assertTrue("安全正则过滤应在极短时间完成，实际 ${elapsedMs}ms", elapsedMs < 500L)
        assertEquals(listOf("正常弹幕", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa!"), result.map { it.text })
    }

    @Test(timeout = 2_000L)
    fun `regex step limit skips only the exhausted rule for the current item`() {
        // 首个分支大量回溯；不设预算时正则最终仍会从第二个分支匹配长串。
        val expensiveRule = "^a*a*a*a*b$|^a+$"
        assertNotNull(DanmakuFilter.compileSafeRegex(expensiveRule))
        val longMatch = item(0L, "a".repeat(128))
        val shortMatch = item(1L, "aaa")
        val laterRuleMatch = item(2L, longMatch.text + "!")
        val filtered = DanmakuFilter.apply(
            listOf(longMatch, shortMatch, laterRuleMatch),
            DanmakuFilterConfig(blockedRegexes = listOf(expensiveRule, "!$"), collapseDuplicates = false),
        )
        assertEquals(listOf(longMatch), filtered)

        listOf(".*.*", ".+.+", "(?:a|aa)+").forEach { assertNull(it, DanmakuFilter.compileSafeRegex(it)) }
        assertNotNull(DanmakuFilter.compileSafeRegex("(?:foo|bar)+"))
    }

    @Test
    fun `DanmakuFilter noise rules distinguish emote-only, symbol-only, numeric 666 and length bounds`() {
        val emoteSpec = EmoteSpec("https://i0.hdslb.com/bfs/live/e.png", "[大笑]")
        val items = listOf(
            item(1000L, "害怕", emotes = mapOf("害怕" to EmoteSpec("https://i0.hdslb.com/bfs/live/big.png", "害怕"))),
            item(1100L, "[大笑] [大笑]", emotes = mapOf("[大笑]" to emoteSpec)),
            item(1200L, "哈哈[大笑]", emotes = mapOf("[大笑]" to emoteSpec)),
            item(1300L, "[doge]"),
            item(1400L, "😂😂🔥"),
            item(1500L, "???"),
            item(1600L, "..."),
            item(1700L, "！！！   "),
            item(1800L, "666"),
            item(1900L, "a"),
            item(2000L, "这是一条超过十个字符的很长很长的弹幕"),
            item(2100L, "刚好合适"),
        )

        // 仅开纯表情过滤：过滤大表情、纯行内表情、括号纯表情与纯 Emoji，保留混排、纯符号与文字
        val noEmoteOnly = DanmakuFilter.apply(
            items,
            DanmakuFilterConfig(collapseDuplicates = false, filterEmoteOnly = true),
        )
        assertEquals(
            listOf("哈哈[大笑]", "???", "...", "！！！   ", "666", "a", "这是一条超过十个字符的很长很长的弹幕", "刚好合适"),
            noEmoteOnly.map { it.text },
        )

        // 仅开纯符号过滤：过滤 ??? / ... / ！！！，保留 666、表情与正常文字
        val noSymbolOnly = DanmakuFilter.apply(
            items,
            DanmakuFilterConfig(collapseDuplicates = false, filterSymbolOnly = true),
        )
        assertFalse("???" in noSymbolOnly.map { it.text })
        assertFalse("..." in noSymbolOnly.map { it.text })
        assertFalse("！！！   " in noSymbolOnly.map { it.text })
        assertTrue("666 含数字不应被纯符号过滤误杀", "666" in noSymbolOnly.map { it.text })
        assertTrue("纯 Emoji 在 filterEmoteOnly=false 时不应被误杀", "😂😂🔥" in noSymbolOnly.map { it.text })

        // 字数上下限过滤
        val lengthBounded = DanmakuFilter.apply(
            items,
            DanmakuFilterConfig(
                collapseDuplicates = false,
                filterEmoteOnly = true,
                filterSymbolOnly = true,
                minTextLength = 2,
                maxTextLength = 8,
            ),
        )
        assertEquals(listOf("哈哈[大笑]", "666", "刚好合适"), lengthBounded.map { it.text })
    }

    @Test
    fun `DanmakuFilter rate limits normal danmaku per second while exempting SuperChat and runs after dedup`() {
        val items = listOf(
            // 同秒内 3 条相同 "666" 先折叠成 1 条，不白白占掉 3 个限流名额
            item(1000L, "666", uid = 1L),
            item(1050L, "666", uid = 2L),
            item(1100L, "666", uid = 3L),
            item(1200L, "普通2", uid = 4L),
            item(1300L, "普通3-应被限流", uid = 5L),
            item(1350L, "SC-1 必须豁免", uid = 6L, kind = DanmakuKind.SUPER_CHAT, price = 50),
            item(1400L, "SC-2 必须豁免", uid = 7L, kind = DanmakuKind.SUPER_CHAT, price = 100),
            item(1500L, "普通4-应被限流", uid = 8L),
            // t=2050ms 时 t=1000ms 已滑出 1 秒窗口，释放名额
            item(2050L, "下一秒普通5", uid = 9L),
        )

        val result = DanmakuFilter.apply(
            items,
            DanmakuFilterConfig(
                collapseDuplicates = true,
                duplicateWindowMillis = 3_000L,
                maxPerSecond = 2,
            ),
        )
        assertEquals(
            listOf("666 (x3)", "普通2", "SC-1 必须豁免", "SC-2 必须豁免", "下一秒普通5"),
            result.map { it.text },
        )
    }

    @Test
    fun `DanmakuFilter fromLegacy maps legacy MonitorConfig switches accurately`() {
        val legacy = MonitorConfig(
            filterDuplicateDanmaku = false,
            recordDanmakuGift = false,
            recordDanmakuSuperChat = false,
        )
        val mapped = DanmakuFilter.fromLegacy(legacy)
        assertFalse(mapped.collapseDuplicates)
        assertFalse(mapped.allowGift)
        assertFalse(mapped.allowSuperChat)
        assertTrue(mapped.allowChat)
        assertTrue(mapped.allowMember)
    }

    // ------------------------------------------------------------------ ASS 样式、透明度、速度与过滤验证

    @Test
    fun `DanmakuExport toAss and toCombinedAss apply fontScale, opacity alpha bytes, areaRatio, speedFactor and filter`() {
        val style = DanmakuStyleConfig(
            fontScale = 1.5f,
            opacity = 0.5f,
            areaRatio = 0.25f,
            speedFactor = 1.6f, // travelMillis = 5000ms
            showNormal = true,
            showSuperChat = true,
        )
        val filter = DanmakuFilterConfig(
            blockedKeywords = listOf("屏蔽词"),
            collapseDuplicates = false,
        )
        val items = listOf(
            item(1_000L, "正常弹幕1"),
            item(1_000L, "包含屏蔽词的弹幕"),
            item(-2_500L, "切入半程弹幕"), // travelMillis=5000ms 时在 t=0 刚好滚到中点
            item(2_000L, "醒目留言内容", user = "老板", uid = 99L, kind = DanmakuKind.SUPER_CHAT, price = 100, holdMillis = 30_000L),
        )

        val ass = DanmakuExport.toAss(items, width = 1920, height = 1080, style = style, filter = filter)
        val expectedFontSize = DanmakuLayout.fontSizeFor(1080, 1.5f) // 51
        val expectedPrimaryAlpha = DanmakuLayout.assAlphaHex(0.5f) // 80
        val expectedOutlineAlpha = DanmakuLayout.assAlphaHex(0.5f * DanmakuLayout.OUTLINE_ALPHA_FACTOR) // 93
        val expectedBackAlpha = DanmakuLayout.assAlphaHex(0.5f * DanmakuLayout.BACK_ALPHA_FACTOR) // BF

        assertTrue(
            "toAss Style 应写入缩放字号与三路 Alpha 通道：$ass",
            ass.contains(
                "Style: Danmaku,Microsoft YaHei,$expectedFontSize," +
                    "&H${expectedPrimaryAlpha}FFFFFF,&H${expectedPrimaryAlpha}FFFFFF," +
                    "&H${expectedOutlineAlpha}000000,&H${expectedBackAlpha}000000,",
            ),
        )
        assertTrue("speedFactor=1.6 时 1s 弹幕应在 6s 结束", ass.contains("Dialogue: 0,0:00:01.00,0:00:06.00,Danmaku"))
        assertFalse("被关键词屏蔽的弹幕不应出现在 ASS 中", ass.contains("包含屏蔽词的弹幕"))

        val combined = DanmakuExport.toCombinedAss(
            items = items,
            width = 1920,
            height = 1080,
            includeNormal = true,
            includeSuperChat = true,
            style = style,
            filter = filter,
        )
        assertTrue("toCombinedAss 应保留按 5000ms 速度仍在屏内的负起点弹幕", combined.contains("切入半程弹幕"))
        assertTrue("toCombinedAss 应写入 SC 卡片文本不透明度 \\1a&H80&", combined.contains("\\1a&H${expectedPrimaryAlpha}&"))
        val expectedScFs = kotlin.math.round(
            DanmakuLayout.superChatMetricsFor(1920f, 1080f, 1.5f).fontSizePx,
        ).toInt()
        assertTrue("SC 卡片字号应随 fontScale=1.5 缩放至 $expectedScFs", combined.contains("\\fs$expectedScFs"))

        // showNormal=false 时不输出滚动弹幕
        val scOnly = DanmakuExport.toCombinedAss(
            items = items,
            width = 1920,
            height = 1080,
            style = style.copy(showNormal = false, showSuperChat = true),
            filter = filter,
        )
        assertFalse(scOnly.contains("正常弹幕1"))
        assertTrue(scOnly.contains("醒目留言内容"))
    }

    @Test
    fun `ASS SuperChat preserves line breaks and escapes each line independently`() {
        val msg = item(1_000L, "{first}\r\nsecond\\N", kind = DanmakuKind.SUPER_CHAT)
        val ass = DanmakuExport.toCombinedAss(listOf(msg), width = 1920, height = 1080)
        val bodies = ass.lineSequence().filter { "\\b0\\c&HF6F6F6&" in it }.toList()
        assertEquals(1, bodies.size)
        assertTrue(bodies.single().endsWith("}｛first｝\\Nsecond＼N"))
    }

    // ------------------------------------------------------------------ Skia 渲染器与预览公式一致性

    @Test
    fun `DanmakuOverlayRenderer matches DanmakuLayout parity, applies opacity once without squaring, and honors speed, area and filter`() {
        val magentaUrl = "https://i0.hdslb.com/bfs/live/parity_magenta.png"
        val magentaImg = makeSolidSkiaImage(64, 64, 0xFFFF00FF.toInt())
        try {
            val items = listOf(
                item(
                    atMillis = 1_000L,
                    text = "测试[洋红]",
                    emotes = mapOf("[洋红]" to EmoteSpec(magentaUrl, "[洋红]")),
                ),
                item(atMillis = 1_000L, text = "该条包含黑名单热词"),
                item(atMillis = 1_000L, text = "SC测试", user = "老板", uid = 5L, kind = DanmakuKind.SUPER_CHAT, price = 100, holdMillis = 60_000L),
            )
            val halfOpacityStyle = DanmakuStyleConfig(
                fontScale = 1.25f,
                opacity = 0.5f,
                areaRatio = 0.25f,
                speedFactor = 1.6f,
                showNormal = true,
                showSuperChat = true,
            )
            val filter = DanmakuFilterConfig(
                blockedKeywords = listOf("黑名单热词"),
                collapseDuplicates = false,
            )

            // 验证 Spec 解析
            val spec = DanmakuOverlaySpec(
                items = items,
                includeNormal = true,
                includeSuperChat = true,
                style = halfOpacityStyle,
                filter = filter,
            )
            assertEquals(2, spec.resolvedItems().size)
            assertTrue(spec.hasAnyEmotes())
            assertFalse(spec.copy(style = halfOpacityStyle.copy(showNormal = false)).hasAnyEmotes())

            // 验证 Skia 渲染器参数与 DanmakuLayout 100% 同源，且表情像素 alpha 严格等于 ~128（绝不二次折减成 64）
            DanmakuOverlayRenderer(
                videoWidth = 1280,
                videoHeight = 720,
                items = items,
                emoteImages = mapOf(magentaUrl to magentaImg),
                includeNormal = true,
                includeSuperChat = true,
                style = halfOpacityStyle,
                filter = filter,
            ).use { renderer ->
                val expectedFont = DanmakuLayout.fontSizeFor(720f, 1.25f)
                val expectedLaneH = expectedFont * DanmakuLayout.LANE_SPACING
                val expectedLanes = DanmakuLayout.laneCountFor(720f, expectedLaneH, 0.25f)
                val expectedTravel = DanmakuLayout.travelMillisFor(1.6f)

                assertEquals(expectedFont, renderer.fontSize, 0.001f)
                assertEquals(expectedLanes, renderer.laneCount)
                assertEquals(expectedTravel, renderer.travelMillis)
                assertEquals(128, renderer.opacityAlphaByte)
                assertEquals(1, renderer.track!!.size) // 屏蔽词已被过滤

                // t=3500ms（已过 2500ms = 50% 行程），洋红表情在画面中央
                val pixels = renderer.snapshotPixels(3_500L)
                val maxMagentaAlpha = maxAlphaForColorRatio(pixels)
                assertTrue(
                    "opacity=0.5 时表情像素 alpha 应约 128（不得双重折减为 64），实际=$maxMagentaAlpha",
                    abs(maxMagentaAlpha - 128) <= 6,
                )

                // SC 卡片在左下角也应按 0.5 缩放 alpha（顶部标题原 255 -> 约 128）
                val maxBottomLeftAlpha = maxAlphaInBottomLeft(pixels, 1280, 720)
                assertTrue(
                    "opacity=0.5 时 SC 卡片 alpha 应约 128，实际=$maxBottomLeftAlpha",
                    abs(maxBottomLeftAlpha - 128) <= 6,
                )

                // 验证快速模式下 6500ms 时弹幕已离开屏幕（1000 + 5000 = 6000 < 6500）
                val afterExit = renderer.track!!.xAt(0, 6_500L, 0f, 1280f)
                assertTrue("speedFactor=1.6 在 6500ms 时应已滑出左边界，实际 x=$afterExit", afterExit < -renderer.track!!.widthAt(0))
            }

            // 对比 areaRatio=0.25 vs 0.80 的条带高度与轨道数
            DanmakuOverlayRenderer(
                videoWidth = 1280,
                videoHeight = 720,
                items = items.take(1),
                emoteImages = mapOf(magentaUrl to magentaImg),
                includeNormal = true,
                includeSuperChat = false,
                style = DanmakuStyleConfig(areaRatio = 0.25f),
            ).use { quarter ->
                DanmakuOverlayRenderer(
                    videoWidth = 1280,
                    videoHeight = 720,
                    items = items.take(1),
                    emoteImages = mapOf(magentaUrl to magentaImg),
                    includeNormal = true,
                    includeSuperChat = false,
                    style = DanmakuStyleConfig(areaRatio = 0.8f),
                ).use { full ->
                    assertTrue("1/4 屏轨道数应小于 80% 屏", quarter.laneCount < full.laneCount)
                    assertTrue("1/4 屏无 SC 条带高度应显著小于 80% 屏", quarter.overlayHeight < full.overlayHeight)
                }
            }
        } finally {
            magentaImg.close()
        }
    }

    // ------------------------------------------------------------------ TimelineDanmaku 透传

    @Test
    fun `TimelineDanmaku projectSliceDanmakuItems and exportSyncedDanmakuAss apply style and filter`() {
        val session = tmp.newFolder("timeline_session")
        val seg0 = File(session, "seg_000.flv").apply { writeText("stub") }
        SessionMetaStore.write(
            session,
            SessionMeta(
                platform = PlatformId.BILIBILI,
                roomId = "100",
                startedAtMillis = 1_000L,
                segments = listOf(SegmentSpan("seg_000.flv", 0L, 20_000L)),
            ),
        )
        val store = DanmakuStore.open(session)
        store.append(item(2_000L, "保留弹幕"))
        store.append(item(3_000L, "广告刷屏"))
        store.append(item(4_000L, "666"))
        store.append(item(4_500L, "666"))
        store.finish()

        val slices = listOf(ExportSlice(seg0, inMillis = 0L, outMillis = 20_000L, atMillis = 0L, speed = 1.0f))
        val filter = DanmakuFilterConfig(blockedKeywords = listOf("广告"), collapseDuplicates = true)
        val style = DanmakuStyleConfig(fontScale = 1.4f, opacity = 0.6f, speedFactor = 1.25f)

        val projected = projectSliceDanmakuItems(slices, style = style, filter = filter)
        assertEquals(listOf("保留弹幕", "666 (x2)"), projected.map { it.text })

        val outAss = File(tmp.root, "timeline_styled.ass")
        val written = exportSyncedDanmakuAss(
            slices = slices,
            width = 1920,
            height = 1080,
            outFile = outAss,
            style = style,
            filter = filter,
        )
        assertNotNull(written)
        val assText = outAss.readText(Charsets.UTF_8)
        assertTrue(assText.contains("保留弹幕"))
        assertTrue(assText.contains("666 (x2)"))
        assertFalse(assText.contains("广告刷屏"))
        assertTrue(assText.contains("&H${DanmakuLayout.assAlphaHex(0.6f)}FFFFFF"))
        assertTrue(assText.contains("Style: Danmaku,Microsoft YaHei,${DanmakuLayout.fontSizeFor(1080, 1.4f)},"))

        // 若全部被过滤空，exportSyncedDanmakuAss 返回 null 且不写空文件
        val emptyAss = File(tmp.root, "filtered_empty.ass")
        val none = exportSyncedDanmakuAss(
            slices = slices,
            width = 1920,
            height = 1080,
            outFile = emptyAss,
            filter = DanmakuFilterConfig(allowChat = false),
        )
        assertNull(none)
        assertFalse(emptyAss.exists())
    }

    @Test
    fun `TimelineDanmaku clips SuperChat at exact cut boundaries and merges adjacent projections`() {
        val session = File(tmp.root, "session")
        val video = File(session, "session.mp4")
        val sourceSc = item(1_001L, "跨切片", kind = DanmakuKind.SUPER_CHAT, holdMillis = 2_000L)
        val first = ExportSlice(video, inMillis = 0L, outMillis = 2_000L, atMillis = 0L, speed = 2f)
        val second = ExportSlice(video, inMillis = 2_000L, outMillis = 2_500L, atMillis = 1_000L)
        fun project(vararg slices: ExportSlice) = projectSliceDanmakuItems(
            slices.toList(),
            sessionDirOf = { session },
            reader = { listOf(sourceSc) },
        )

        val clipped = sourceSc.copy(atMillis = 500L, holdMillis = 500L)
        assertEquals(listOf(clipped), project(first))
        assertFalse(SuperChatLogic.isSuperChatActive(clipped, 1_000L))
        assertEquals(listOf(clipped.copy(holdMillis = 1_000L)), project(first, second))
        assertEquals(
            listOf(clipped, sourceSc.copy(atMillis = 1_100L, holdMillis = 500L)),
            project(first, second.copy(atMillis = 1_100L)),
        )
        assertTrue(project(first.copy(inMillis = 2_000L, outMillis = 2_001L)).isEmpty())
    }

    // ------------------------------------------------------------------ 配置持久化与跨端导入导出兼容

    @Test
    fun `ConfigCodec, MonitorStore and ConfigTransfer persist and migrate danmakuStyle and danmakuFilter cleanly`() = runBlocking {
        // 1. 旧版无 danmakuStyle / danmakuFilter 的 JSON 零报错向后兼容
        val legacyJson = JSONObject(
            """
            {
              "segmentMinutes": 30,
              "filterDuplicateDanmaku": false,
              "recordDanmakuSuperChat": true
            }
            """.trimIndent(),
        )
        val decodedLegacy = ConfigCodec.decodeConfig(legacyJson)
        assertEquals(DanmakuStyleConfig(), decodedLegacy.danmakuStyle)
        assertFalse("旧配置 filterDuplicateDanmaku=false 应兼容映射到 danmakuFilter.collapseDuplicates", decodedLegacy.danmakuFilter.collapseDuplicates)
        assertTrue(decodedLegacy.danmakuFilter.allowChat)

        // 2. MonitorStore 落盘读写完整往返（含异常值安全裁剪）
        val storeFile = File(tmp.newFolder("cfg_store"), "monitor.json")
        val customStyle = DanmakuStyleConfig(
            fontScale = 1.35f,
            opacity = 0.7f,
            areaRatio = 0.5f,
            speedFactor = 1.25f,
            showNormal = true,
            showSuperChat = false,
        )
        val customFilter = DanmakuFilterConfig(
            blockedKeywords = listOf("广告", "代练"),
            blockedRegexes = listOf("^刷屏\\d+$"),
            blockedUsers = listOf("黑粉", "123456"),
            collapseDuplicates = true,
            duplicateWindowMillis = 5_000L,
            allowChat = true,
            allowGift = false,
            allowSuperChat = true,
            allowMember = false,
            allowOther = false,
            filterEmoteOnly = true,
            filterSymbolOnly = true,
            minTextLength = 2,
            maxTextLength = 40,
            maxPerSecond = 8,
        )
        val store = MonitorStore(storeFile)
        store.updateConfig { it.copy(danmakuStyle = customStyle, danmakuFilter = customFilter) }
        store.flush()

        val reloaded = MonitorStore(storeFile)
        assertEquals(customStyle, reloaded.config.value.danmakuStyle)
        assertEquals(customFilter, reloaded.config.value.danmakuFilter)

        // 3. ConfigTransfer 跨端导出与导入
        val exported = ConfigTransfer.export(
            config = reloaded.config.value,
            streamers = emptyList(),
            nowMillis = 1_700_000_000_000L,
        )
        val parsed = ConfigTransfer.parse(exported)!!
        val applied = ConfigTransfer.applyImportedConfig(MonitorConfig(), parsed)
        assertEquals(customStyle, applied.danmakuStyle)
        assertEquals(customFilter, applied.danmakuFilter)

        // 4. 导入旧版不含 danmakuStyle/danmakuFilter 的传输文件时保留本地样式与过滤规则
        val strippedRoot = JSONObject(exported).apply {
            getJSONObject("config").remove("danmakuStyle")
            getJSONObject("config").remove("danmakuFilter")
        }
        val parsedOld = ConfigTransfer.parse(strippedRoot.toString())!!
        val keptLocal = ConfigTransfer.applyImportedConfig(reloaded.config.value, parsedOld)
        assertEquals(customStyle, keptLocal.danmakuStyle)
        assertEquals(customFilter.blockedKeywords, keptLocal.danmakuFilter.blockedKeywords)
    }

    @Test
    fun `config decode import and export agree on canonical duplicate collapse`() {
        val local = MonitorConfig(danmakuFilter = DanmakuFilterConfig(collapseDuplicates = false))
        fun assertSynced(expected: Boolean, config: MonitorConfig) {
            assertEquals(expected, config.danmakuFilter.collapseDuplicates)
            assertEquals(expected, config.filterDuplicateDanmaku)
        }
        fun transfer(raw: JSONObject): MonitorConfig {
            val doc = JSONObject().put("kind", ConfigTransfer.KIND).put("config", raw)
                .put("streamers", org.json.JSONArray())
            return ConfigTransfer.applyImportedConfig(local, requireNotNull(ConfigTransfer.parse(doc.toString())))
        }

        for (canonical in listOf(false, true)) {
            val explicit = JSONObject().put("collapseDuplicates", canonical)
            val conflict = JSONObject().put("danmakuFilter", explicit).put("filterDuplicateDanmaku", !canonical)
            val canonicalOnly = JSONObject().put("danmakuFilter", explicit)
            val legacyOnly = JSONObject().put("filterDuplicateDanmaku", canonical)
            val partialWithLegacy = JSONObject().put("danmakuFilter", JSONObject()).put("filterDuplicateDanmaku", canonical)
            val mobileAlias = JSONObject().put("collapseSimilarDanmaku", canonical)
            for (raw in listOf(conflict, canonicalOnly, legacyOnly, partialWithLegacy, mobileAlias)) {
                assertSynced(canonical, ConfigCodec.decodeConfig(raw))
                assertSynced(canonical, transfer(raw))
            }

            val divergent = MonitorConfig(
                filterDuplicateDanmaku = !canonical,
                danmakuFilter = DanmakuFilterConfig(collapseDuplicates = canonical),
            )
            val encoded = ConfigCodec.encodeConfig(divergent)
            val exported = JSONObject(ConfigTransfer.export(divergent, emptyList(), 0L)).getJSONObject("config")
            for (json in listOf(encoded, exported)) {
                assertEquals(canonical, json.getBoolean("filterDuplicateDanmaku"))
                assertEquals(canonical, json.getJSONObject("danmakuFilter").getBoolean("collapseDuplicates"))
            }
            assertEquals(canonical, exported.getBoolean("collapseSimilarDanmaku"))
        }

        assertSynced(MonitorConfig().danmakuFilter.collapseDuplicates, ConfigCodec.decodeConfig(JSONObject()))
        assertSynced(false, transfer(JSONObject()))
        assertSynced(false, transfer(JSONObject().put("danmakuFilter", JSONObject())))
    }

    @Test
    fun `DanmakuBurnWorker honors explicit filter and style instead of reusing stale danmaku ass`() = runBlocking {
        val sessionDir = tmp.newFolder("burn_filter_session")
        File(sessionDir, RecordingStorage.MP4_NAME).writeBytes(byteArrayOf(0, 0, 0, 1))
        val store = DanmakuStore.open(sessionDir)
        store.append(item(1_000L, "广告刷屏内容"))
        store.finish()
        // 预先放置一份录播期遗留的旧 danmaku.ass
        File(sessionDir, "danmaku.ass").writeText(
            DanmakuExport.toAss(DanmakuStore.read(sessionDir), 1280, 720),
            Charsets.UTF_8,
        )

        // 当最新 filter 过滤掉全部弹幕时，不得沿用旧 danmaku.ass，应安全中止返回 null
        val filteredOut = DanmakuBurnWorker.burnDanmaku(
            sessionDir = sessionDir,
            ffmpegBin = "nonexistent-ffmpeg-bin",
            hwPreference = "none",
            filter = DanmakuFilterConfig(blockedKeywords = listOf("广告")),
        )
        assertNull("全部弹幕被 filter 拦截时不应退回烧录陈旧 danmaku.ass", filteredOut)

        // 当 style 关闭全部显示开关时同样直接返回 null
        val hiddenByStyle = DanmakuBurnWorker.burnDanmaku(
            sessionDir = sessionDir,
            ffmpegBin = "nonexistent-ffmpeg-bin",
            hwPreference = "none",
            style = DanmakuStyleConfig(showNormal = false, showSuperChat = false),
            filter = DanmakuFilterConfig(collapseDuplicates = false),
        )
        assertNull("showNormal 与 showSuperChat 均关闭时不应烧录", hiddenByStyle)
        assertFalse(
            "不得遗留临时 danmaku.burn.*.ass 文件",
            sessionDir.listFiles().orEmpty().any { it.name.startsWith("danmaku.burn.") },
        )
    }

    // ------------------------------------------------------------------ 辅助像素工具

    private fun makeSolidSkiaImage(width: Int, height: Int, argb: Int): SkiaImage {
        val surface = Surface.makeRaster(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
        try {
            Paint().use { p ->
                p.color = argb
                surface.canvas.drawRect(Rect.makeWH(width.toFloat(), height.toFloat()), p)
            }
            surface.makeImageSnapshot().use { img ->
                return SkiaImage.makeFromEncoded(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        } finally {
            surface.close()
        }
    }

    /** 扫描 BGRA 预乘缓冲中偏洋红像素（R & B 显著大于 G）的最大 alpha 值。 */
    private fun maxAlphaForColorRatio(bgra: ByteArray): Int {
        var maxA = 0
        var i = 0
        while (i + 3 < bgra.size) {
            val b = bgra[i].toInt() and 0xFF
            val g = bgra[i + 1].toInt() and 0xFF
            val r = bgra[i + 2].toInt() and 0xFF
            val a = bgra[i + 3].toInt() and 0xFF
            if (a > 0 && r > 80 && b > 80 && g < 20) {
                if (a > maxA) maxA = a
            }
            i += 4
        }
        return maxA
    }

    private fun maxAlphaInBottomLeft(bgra: ByteArray, width: Int, height: Int): Int {
        var maxA = 0
        for (y in (height * 2 / 3) until height) {
            for (x in 0 until (width / 2)) {
                val a = bgra[(y * width + x) * 4 + 3].toInt() and 0xFF
                if (a > maxA) maxA = a
            }
        }
        return maxA
    }
}
