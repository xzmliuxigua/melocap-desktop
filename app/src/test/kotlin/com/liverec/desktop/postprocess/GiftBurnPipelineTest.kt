package com.liverec.desktop.postprocess

import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.danmaku.EmoteSpec
import com.liverec.desktop.danmaku.GiftMeta
import com.liverec.desktop.danmaku.isGiftBannerEvent
import com.liverec.desktop.danmaku.isScrollingDanmaku
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.SWITCH_OFF
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.editing.ClipExportOptions
import com.liverec.desktop.editing.ClipMaterial
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.editing.EditingExportController
import com.liverec.desktop.editing.ExportPlan
import com.liverec.desktop.editing.ExportSlice
import com.liverec.desktop.editing.FilmExporter
import com.liverec.desktop.editing.FilmOutcome
import com.liverec.desktop.editing.MaterialPart
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.recorder.RoomOverrides
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GiftBurnPipelineTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val chat = DanmakuItem(3_000L, "普通弹幕", "viewer", 1L)
    private val gift = DanmakuItem(
        1_000L, "送出小心心", "sender", 2L, DanmakuKind.GIFT,
        holdMillis = 6_000L,
        gift = GiftMeta(sourcePlatform = "bilibili", giftName = "小心心"),
    )
    private val sc = DanmakuItem(4_000L, "醒目留言", "supporter", 3L, DanmakuKind.SUPER_CHAT, price = 30)

    @Test
    fun `whole-session options allow each layer on its own and default to all on`() {
        val defaults = DanmakuBurnOptions()
        assertTrue(defaults.includeNormal && defaults.includeGiftBanners && defaults.includeSuperChat)
        assertTrue(defaults.hasAnyLayer)
        assertTrue(DanmakuBurnOptions(includeGiftBanners = false, includeSuperChat = false).hasAnyLayer)
        assertTrue(DanmakuBurnOptions(includeNormal = false, includeSuperChat = false).hasAnyLayer)
        assertTrue(DanmakuBurnOptions(includeNormal = false, includeGiftBanners = false).hasAnyLayer)
        assertFalse(DanmakuBurnOptions(false, false, false).hasAnyLayer)
    }

    @Test
    fun `a gift without an icon and an SC without emotes each use Skia`() {
        val giftOnly = DanmakuOverlaySpec(listOf(gift), includeNormal = false, includeGiftBanners = true)
        val scOnly = DanmakuOverlaySpec(listOf(sc), includeNormal = false, includeSuperChat = true)
        for (spec in listOf(giftOnly, scOnly)) {
            assertEquals(DanmakuBurnStrategy.SKIA, DanmakuBurnWorker.resolveBurnStrategy(spec, true, 8_000L))
            assertEquals(DanmakuBurnStrategy.ASS, DanmakuBurnWorker.resolveBurnStrategy(spec, false, 8_000L))
            assertEquals(DanmakuBurnStrategy.ASS, DanmakuBurnWorker.resolveBurnStrategy(spec, true, 0L))
        }
    }

    @Test
    fun `plain scrolling text uses ASS and a scrolling emote requests Skia`() {
        val withEmote = chat.copy(emotes = mapOf("[图]" to EmoteSpec("https://example.invalid/emote.png", "[图]")))
        assertEquals(
            DanmakuBurnStrategy.ASS,
            DanmakuBurnWorker.resolveBurnStrategy(DanmakuOverlaySpec(listOf(chat, gift, sc)), true, 8_000L),
        )
        assertEquals(
            DanmakuBurnStrategy.SKIA,
            DanmakuBurnWorker.resolveBurnStrategy(DanmakuOverlaySpec(listOf(withEmote)), true, 8_000L),
        )
        assertEquals(
            DanmakuBurnStrategy.SKIP,
            DanmakuBurnWorker.resolveBurnStrategy(DanmakuOverlaySpec(listOf(gift, sc)), true, 8_000L),
        )
    }

    @Test
    fun `all layers off skips whole-session burn without changing existing ASS or video`() = runBlocking {
        val dir = writeSession("all-off", PlatformId.BILIBILI, chat, gift, sc)
        val originalAss = RecordingStorage.danmakuAssIn(dir).apply { writeText("已有外挂弹幕") }
        val originalBurn = RecordingStorage.danmakuMp4In(dir).apply { writeText("已有压制成品") }
        val before = dir.list().orEmpty().toSet()
        assertEquals(
            DanmakuBurnStrategy.SKIP,
            DanmakuBurnWorker.resolveBurnStrategy(
                DanmakuOverlaySpec(listOf(chat, gift, sc), includeNormal = false), true, 8_000L,
            ),
        )
        val output = DanmakuBurnWorker.burnDanmaku(
            sessionDir = dir,
            ffmpegBin = File(temp.root, "missing-ffmpeg").absolutePath,
            hwPreference = "none",
            options = DanmakuBurnOptions(false, false, false),
        ) { error("空任务不应开始编码") }
        assertNull(output)
        assertEquals(before, dir.list().orEmpty().toSet())
        assertEquals("已有外挂弹幕", originalAss.readText())
        assertEquals("已有压制成品", originalBurn.readText())
    }

    @Test
    fun `conversion retry queues the original gift-only options and room overrides`() = runBlocking {
        val sessionDir = temp.newFolder("no-media")
        val overrides = RoomOverrides(autoConvertToMp4 = SWITCH_OFF)
        val options = DanmakuBurnOptions(includeNormal = false, includeSuperChat = false)
        val originalId = ConversionController.enqueue(sessionDir, ConvertMode.BURN_DANMAKU, overrides, options)
        var retriedId: String? = null
        try {
            val original = awaitFailedTask(originalId)
            assertEquals(options, original.burnOptions)

            val newId = checkNotNull(ConversionController.retry(originalId))
            retriedId = newId
            val retried = awaitFailedTask(newId)
            assertNotEquals(originalId, retried.id)
            assertEquals(sessionDir, retried.sessionDir)
            assertEquals(ConvertMode.BURN_DANMAKU, retried.mode)
            assertEquals(overrides, retried.overrides)
            assertEquals(options, retried.burnOptions)
        } finally {
            ConversionController.remove(originalId)
            retriedId?.let(ConversionController::remove)
        }
    }

    @Test
    fun `editing export projects exactly the enabled layers`() = runBlocking {
        val dir = writeSession("bili", PlatformId.BILIBILI, gift, chat, sc)
        val segment = ClipSegment.Video(ClipSource.session(dir.name), 2_000L, 5_000L)
        val allOn = ClipExportOptions(burnDanmaku = true)
        val cases = listOf(
            allOn.copy(includeNormalDanmaku = false, includeSuperChat = false) to listOf(gift.text),
            allOn.copy(includeNormalDanmaku = false, burnGiftBanners = false) to listOf(sc.text),
            allOn.copy(includeSuperChat = false, burnGiftBanners = false) to listOf(chat.text),
            allOn.copy(includeNormalDanmaku = false) to listOf(gift.text, sc.text),
            allOn.copy(includeSuperChat = false) to listOf(gift.text, chat.text),
            allOn.copy(burnGiftBanners = false) to listOf(chat.text, sc.text),
            allOn to listOf(gift.text, chat.text, sc.text),
            allOn.copy(includeNormalDanmaku = false, includeSuperChat = false, burnGiftBanners = false) to emptyList(),
        )
        for ((options, expected) in cases) {
            val prepared = EditingExportController.prepareDanmakuBurn(options, listOf(segment), false, temp.root)
            assertEquals(options.toString(), expected.isNotEmpty(), options.hasAnyDanmakuLayer)
            if (expected.isEmpty()) {
                assertNull(prepared.overlay)
                assertTrue(prepared.note.orEmpty().contains("没有勾选"))
            } else {
                val overlay = checkNotNull(prepared.overlay)
                assertNull(prepared.note)
                assertEquals(expected, overlay.items.map { it.text })
                assertEquals(PlatformId.BILIBILI, overlay.sessionPlatform)
                assertEquals(options.includeNormalDanmaku, overlay.includeNormal)
                assertEquals(options.includeSuperChat, overlay.includeSuperChat)
                assertEquals(options.burnGiftBanners, overlay.includeGiftBanners)
                if (options.burnGiftBanners) {
                    val banner = overlay.items.first()
                    assertEquals(0L, banner.atMillis)
                    assertEquals(3_000L, banner.holdMillis)
                    assertTrue(overlay.shouldUseSkiaOverlay())
                }
                if (options.includeSuperChat) assertEquals(1_000L, overlay.items.last().holdMillis)
            }
        }
        val disabled = EditingExportController.prepareDanmakuBurn(
            allOn.copy(burnDanmaku = false), listOf(segment), false, temp.root,
        )
        assertNull(disabled.overlay)
        assertNull(disabled.note)
    }

    @Test
    fun `editing export scales scrolling super chat and gift banner timing at double speed`() = runBlocking {
        val dir = writeSession(
            "double-speed",
            PlatformId.BILIBILI,
            chat.copy(atMillis = 6_000L),
            sc.copy(atMillis = 2_000L, holdMillis = 4_000L),
            gift.copy(atMillis = 8_000L, holdMillis = 4_000L),
        )
        val material = ClipMaterial(listOf(MaterialPart(File(dir, "whole.mp4"), 0L, 10_000L)))
        val segment = ClipSegment.Video(
            source = ClipSource.session(dir.name),
            range = ClipRange(0L, 10_000L),
            speed = 2f,
        )

        val overlay = checkNotNull(
            EditingExportController.prepareDanmakuBurn(
                options = ClipExportOptions(burnDanmaku = true),
                segments = listOf(segment),
                collapseDuplicates = false,
                recordingsRoot = temp.root,
                materialOf = { material },
            ).overlay,
        )

        assertEquals(listOf(sc.text, chat.text, gift.text), overlay.items.map { it.text })
        assertEquals(listOf(1_000L, 3_000L, 4_000L), overlay.items.map { it.atMillis })
        assertEquals(listOf(2_000L, 0L, 1_000L), overlay.items.map { it.holdMillis })
    }

    @Test
    fun `editing export skips deleted middle parts and scales each remaining window`() = runBlocking {
        val dir = writeSession(
            "deleted-middle-part",
            PlatformId.BILIBILI,
            chat.copy(atMillis = 3_000L, text = "前段弹幕"),
            gift.copy(atMillis = 3_000L, holdMillis = 6_000L, text = "前段礼物"),
            chat.copy(atMillis = 7_000L, text = "已删段弹幕"),
            gift.copy(atMillis = 7_000L, text = "已删段礼物"),
            sc.copy(atMillis = 9_000L, holdMillis = 4_000L),
            chat.copy(atMillis = 11_000L, text = "后段弹幕"),
            gift.copy(atMillis = 11_000L, holdMillis = 4_000L, text = "后段礼物"),
        )
        val material = ClipMaterial(
            listOf(
                MaterialPart(File(dir, "seg_000.flv"), 0L, 4_000L),
                MaterialPart(File(dir, "seg_002.flv"), 10_000L, 16_000L),
            ),
        )
        val segment = ClipSegment.Video(
            source = ClipSource.session(dir.name),
            range = ClipRange(2_000L, 14_000L),
            speed = 2f,
        )

        val overlay = checkNotNull(
            EditingExportController.prepareDanmakuBurn(
                options = ClipExportOptions(burnDanmaku = true),
                segments = listOf(segment),
                collapseDuplicates = false,
                recordingsRoot = temp.root,
                materialOf = { material },
            ).overlay,
        )

        assertEquals(
            listOf("前段弹幕", "前段礼物", sc.text, "后段弹幕", "后段礼物"),
            overlay.items.map { it.text },
        )
        assertEquals(listOf(500L, 500L, 1_000L, 1_500L, 1_500L), overlay.items.map { it.atMillis })
        assertEquals(listOf(0L, 500L, 1_500L, 0L, 1_500L), overlay.items.map { it.holdMillis })
        assertFalse(overlay.items.any { it.text.contains("已删段") })
    }

    @Test
    fun `editing export density limit preserves every selected gift banner`() = runBlocking {
        val gifts = listOf(
            gift.copy(atMillis = 0L, text = "礼物甲", gift = GiftMeta(sourcePlatform = "bilibili", giftName = "甲")),
            gift.copy(atMillis = 100L, text = "礼物乙", gift = GiftMeta(sourcePlatform = "bilibili", giftName = "乙")),
            gift.copy(atMillis = 200L, text = "礼物丙", gift = GiftMeta(sourcePlatform = "bilibili", giftName = "丙")),
        )
        val items = gifts + listOf(
            chat.copy(atMillis = 300L, text = "普通甲"),
            chat.copy(atMillis = 400L, text = "普通乙"),
        )
        val dir = writeSession("gift-density", PlatformId.BILIBILI, *items.toTypedArray())
        val segment = ClipSegment.Video(ClipSource.session(dir.name), 0L, 5_000L)

        val overlay = checkNotNull(
            EditingExportController.prepareDanmakuBurn(
                options = ClipExportOptions(burnDanmaku = true),
                segments = listOf(segment),
                collapseDuplicates = false,
                recordingsRoot = temp.root,
                danmakuFilter = DanmakuFilterConfig(collapseDuplicates = false, maxPerSecond = 1),
            ).overlay,
        )

        assertEquals(listOf("礼物甲", "礼物乙", "礼物丙", "普通甲"), overlay.items.map { it.text })
        assertEquals(listOf(0L, 100L, 200L, 300L), overlay.items.map { it.atMillis })
    }

    @Test
    fun `editing export keeps Bilibili legacy gifts without reclassifying gifts from mixed sources`() = runBlocking {
        val legacyLabel = "旧 B 站礼物 ×3"
        val bili = writeSession(
            "bili-legacy", PlatformId.BILIBILI,
            gift.copy(atMillis = 0L, text = "刚好到期", gift = null, holdMillis = 2_000L),
            gift.copy(text = legacyLabel, gift = null),
            gift.copy(atMillis = 5_000L, text = "落在出点", gift = null),
        )
        val otherGift = gift.copy(atMillis = 2_500L, text = "其他来源旧礼物", gift = null)
        val options = ClipExportOptions(burnDanmaku = true)
        for (platform in listOf(PlatformId.DOUYIN, null)) {
            val other = writeSession("other-${platform?.key ?: "no-meta"}", platform, otherGift)
            val segments = listOf(
                ClipSegment.Still(ClipSource.file("media/title.png"), 1_000L),
                ClipSegment.Video(ClipSource.session(bili.name), 2_000L, 5_000L),
                ClipSegment.Video(ClipSource.session(other.name), 2_000L, 5_000L),
            )
            val mixed = EditingExportController.prepareDanmakuBurn(options, segments, false, temp.root)
            val overlay = checkNotNull(mixed.overlay)
            assertNull(overlay.sessionPlatform)
            assertEquals(listOf(legacyLabel, otherGift.text), overlay.items.map { it.text })
            assertEquals(listOf(1_000L, 4_500L), overlay.items.map { it.atMillis })
            assertTrue(overlay.items[0].isGiftBannerEvent(overlay.sessionPlatform))
            assertTrue(overlay.items[1].isScrollingDanmaku(overlay.sessionPlatform))

            val giftOnlyAss = DanmakuExport.toCombinedAss(
                items = overlay.items,
                width = 1920,
                height = 1080,
                includeNormal = false,
                includeSuperChat = false,
                includeGiftBanners = true,
                sessionPlatform = overlay.sessionPlatform,
            )
            assertTrue(giftOnlyAss.lineSequence().any { it.startsWith("Dialogue:") && it.endsWith(legacyLabel) })
            assertFalse(otherGift.text in giftOnlyAss)

            val scrolling = EditingExportController.prepareDanmakuBurn(
                options.copy(burnGiftBanners = false), segments, false, temp.root,
            )
            assertEquals(listOf(otherGift.text), scrolling.overlay?.items?.map { it.text })
        }
    }

    @Test
    fun `film exporter rejects adding banners to an already-burned input`() = runBlocking {
        val burned = RecordingStorage.danmakuMp4In(temp.newFolder()).apply { writeText("已有压制成品") }
        val output = File(temp.root, "output.mp4")
        val outcome = FilmExporter.export(
            plan = ExportPlan.Ready(listOf(ExportSlice(burned, 0L, 8_000L, 0L)), emptyList(), 8_000L, 0L),
            output = output,
            ffmpegBin = File(temp.root, "missing-ffmpeg").absolutePath,
            subtitleMode = "none",
            burnDanmakuOverlay = DanmakuOverlaySpec(listOf(gift), includeNormal = false, includeGiftBanners = true),
        )
        assertTrue(outcome is FilmOutcome.Failed && outcome.reason.contains("已压制弹幕"))
        assertFalse(output.exists())
    }

    @Test
    fun `prepareDanmakuBurn applies offsetMillis before slicing to keep boundary danmaku`() = runBlocking {
        val dir = writeSession(
            "offset_room/session",
            PlatformId.BILIBILI,
            DanmakuItem(atMillis = 1_000L, text = "入点前偏移进来", user = "观众A", uid = 1L, kind = DanmakuKind.CHAT),
            DanmakuItem(atMillis = 9_500L, text = "出点前被推走", user = "观众B", uid = 2L, kind = DanmakuKind.CHAT),
        )
        val segment = ClipSegment.Video(
            id = "s-offset",
            source = ClipSource.session(dir.relativeTo(temp.root).invariantSeparatorsPath),
            range = ClipRange(3_000L, 10_000L),
        )
        // offsetMillis = +2500ms -> effective window = [500, 7500]
        val prepared = EditingExportController.prepareDanmakuBurn(
            options = ClipExportOptions(burnDanmaku = true, includeNormalDanmaku = true, includeSuperChat = false, burnGiftBanners = false),
            segments = listOf(segment),
            collapseDuplicates = false,
            recordingsRoot = temp.root,
            danmakuOffsetMillis = 2_500L,
        )
        val items = checkNotNull(prepared.overlay).items
        assertEquals(listOf("入点前偏移进来"), items.map { it.text })
        // 1000 - (3000 - 2500) = 500ms
        assertEquals(listOf(500L), items.map { it.atMillis })
    }

    private fun writeSession(name: String, platform: PlatformId?, vararg items: DanmakuItem): File =
        temp.newFolder(name).also { dir ->
            if (platform != null) {
                SessionMetaStore.write(dir, SessionMeta(platform, roomId = "1", startedAtMillis = 0L))
            }
            val store = DanmakuStore.open(dir)
            items.forEach(store::append)
            checkNotNull(store.finish())
        }

    private suspend fun awaitFailedTask(id: String): ConvertTask = withTimeout(10_000L) {
        ConversionController.tasks.first { tasks -> tasks.any { it.id == id && it.phase == ConvertPhase.FAILED } }
            .first { it.id == id }
    }
}
