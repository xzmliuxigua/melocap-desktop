package com.liverec.desktop
import com.liverec.desktop.danmaku.tierColorsFor
import com.liverec.desktop.danmaku.BLUE_TIER
import com.liverec.desktop.danmaku.TEAL_TIER
import com.liverec.desktop.danmaku.GOLD_TIER
import com.liverec.desktop.danmaku.ORANGE_TIER
import com.liverec.desktop.danmaku.RED_TIER

import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.danmaku.SuperChatLogic
import com.liverec.desktop.danmaku.bilibili.DanmakuParser
import com.liverec.desktop.danmaku.bilibili.Parsed
import com.liverec.desktop.data.ConfigCodec
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.data.SubtitleAlign
import com.liverec.desktop.data.SubtitleStyleConfig
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.player.DanmakuArea
import com.liverec.desktop.player.DanmakuOpacity
import com.liverec.desktop.player.PlaybackController
import com.liverec.desktop.player.computeActualSegmentDurationMillis
import com.liverec.desktop.player.computeFrameGlobalMillis
import com.liverec.desktop.player.isAudioClockProgressHealthy
import com.liverec.desktop.translate.SubtitleCue
import com.liverec.desktop.translate.SubtitleOptions
import com.liverec.desktop.translate.SubtitleResult
import com.liverec.desktop.translate.SubtitleService
import com.liverec.desktop.translate.SubtitleTaskQueue
import com.liverec.desktop.translate.standaloneSubtitleTarget
import com.liverec.desktop.translate.SubtitleStore
import com.liverec.desktop.translate.calculateSubtitleBoxX
import com.liverec.desktop.translate.calculateSubtitleBoxY
import com.liverec.desktop.translate.formatSrt
import com.liverec.desktop.translate.formatStyleSummary
import com.liverec.desktop.translate.formatStyledSubtitleAss
import com.liverec.desktop.translate.isWholeSessionVideo
import com.liverec.desktop.translate.loadFileCues
import com.liverec.desktop.translate.stepFontSize
import com.liverec.desktop.translate.stepPosY
import com.liverec.desktop.translate.subtitlePlacement
import com.liverec.desktop.ui.player.danmakuVisibleBottomY
import com.liverec.desktop.ui.player.formatAudioTrackStats
import com.liverec.desktop.ui.player.formatBitrateStats
import com.liverec.desktop.ui.player.formatDanmakuStats
import com.liverec.desktop.ui.player.formatProgressStats
import com.liverec.desktop.ui.player.formatResolutionAndRatio
import com.liverec.desktop.ui.player.formatSegmentStats
import com.liverec.desktop.ui.player.formatVolumeStats
import com.liverec.desktop.ui.player.isDanmakuLaneVisible
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class Batch2PlayerFixesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `CLI 和拖入只把明确打开的目录作为整场`() {
        val dir = tempFolder.newFolder("explicit-session")
        SessionMetaStore.write(dir, SessionMeta(PlatformId.BILIBILI, "123", 1000L))
        val whole = File(dir, "session.mp4").apply { writeText("whole") }
        for (name in listOf("clip_001.mp4", "download.mp4", "seg_002.flv")) {
            val file = File(dir, name).apply { writeText("video") }
            val cli = checkNotNull(buildPlaybackRequest(arrayOf("--play", file.path)))
            val drop = checkNotNull(playbackRequestForTarget(file, "拖入播放"))
            assertNull(cli.sessionDir)
            assertNull(drop.sessionDir)
            assertEquals(listOf(file), cli.files)
            assertEquals(cli.files, drop.files)
        }
        val cli = checkNotNull(buildPlaybackRequest(arrayOf("--play", dir.path)))
        assertEquals(dir, cli.sessionDir)
        assertEquals(listOf(whole), cli.files)
        assertEquals(dir, playbackRequestForTarget(dir, "拖入播放")?.sessionDir)
    }

    @Test
    fun `录制目录内单文件的导入和识别只改同名字幕`() = runBlocking {
        val dir = tempFolder.newFolder("clip-subtitle-target")
        SessionMetaStore.write(dir, SessionMeta(PlatformId.BILIBILI, "123", 1000L))
        SubtitleStore.replace(dir, listOf(SubtitleCue(10L, 900L, "整场")))
        val originals = listOf("session.srt", "subtitles.jsonl").associateWith { File(dir, it).readText() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val queue = SubtitleTaskQueue(scope) { _, _, _ -> SubtitleResult(listOf(SubtitleCue(0, 300, "识别"))) }
        try {
            for (name in listOf("clip_001.mp4", "external.mp4")) {
                val file = File(dir, name).apply { writeText("video") }
                assertEquals(file, standaloneSubtitleTarget(dir, listOf(file)))
                SubtitleService.importSrt(dir, formatSrt(listOf(SubtitleCue(0, 200, "导入"))), file)
                assertEquals("导入", loadFileCues(file).single().source)
                assertTrue(queue.submitForFile(file, SubtitleOptions()))
                withTimeout(3000L) { queue.awaitIdleKey(file.canonicalPath) }
                assertEquals("识别", loadFileCues(file).single().source)
                originals.forEach { (n, text) -> assertEquals(text, File(dir, n).readText()) }
            }
            assertFalse(File(dir, "subtitle-status.json").exists())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `变速不改 streamStartGlobalMillis 且帧时间戳不翻倍`() {
        val dummy = File(tempFolder.root, "sample.flv").apply { writeText("stub") }
        val controller = PlaybackController("ffmpeg", listOf(dummy))
        try {
            assertEquals(0L, controller.streamStartGlobalMillis)
            controller.setSpeed(2.0f)
            assertEquals(0L, controller.streamStartGlobalMillis)

            val atFrame300 = computeFrameGlobalMillis(
                streamStartGlobalMillis = controller.streamStartGlobalMillis,
                frameIndex = 300L,
                frameDurationMs = 1000.0 / 30.0,
            )
            assertEquals(10_000L, atFrame300)
        } finally {
            controller.close()
        }

        // 0.25x 慢速播放 3000ms 内声卡推进 250ms 仍健康，0ms 停摆则判死
        assertTrue(isAudioClockProgressHealthy(advancedMs = 250L, wallElapsedMs = 3_000L, speed = 0.25f))
        assertFalse(isAudioClockProgressHealthy(advancedMs = 0L, wallElapsedMs = 3_000L, speed = 0.25f))
        assertFalse(isAudioClockProgressHealthy(advancedMs = 400L, wallElapsedMs = 3_000L, speed = 1.0f))

        // 段中 seek 后再播到 EOF，实际分段时长应含 segmentOffsetMillis
        assertEquals(
            15_000L,
            computeActualSegmentDurationMillis(
                segmentOffsetMillis = 10_000L,
                decodedFrames = 150L,
                fps = 30.0,
                declaredMillis = 5_000L,
                hasVideo = true,
            ),
        )
    }

    @Test
    fun `四分之一屏弹幕在控制栏顶部留白存在时依然可见`() {
        val bottom720 = danmakuVisibleBottomY(
            heightPx = 720f,
            areaRatio = 0.25f,
            topInsetPx = 120f,
            laneHeight = 36f,
        )
        assertEquals(180f, bottom720, 0.01f)
        assertTrue(isDanmakuLaneVisible(lane = 0, topInsetPx = 120f, laneHeight = 36f, maxBottomY = bottom720))

        // 当小窗口 topInsetPx 接近或超过 height * 0.25 时，至少保底显示 1 条轨道
        val bottomSmall = danmakuVisibleBottomY(
            heightPx = 480f,
            areaRatio = 0.25f,
            topInsetPx = 150f,
            laneHeight = 36f,
        )
        assertEquals(186f, bottomSmall, 0.01f)
        assertTrue(isDanmakuLaneVisible(lane = 0, topInsetPx = 150f, laneHeight = 36f, maxBottomY = bottomSmall))
        assertFalse(isDanmakuLaneVisible(lane = 1, topInsetPx = 150f, laneHeight = 36f, maxBottomY = bottomSmall))
    }

    @Test
    fun `切片无同名字幕时不误挂整场字幕而整场成片正常继承`() {
        val sessionDir = tempFolder.newFolder("clip_sub_test")
        SessionMetaStore.write(sessionDir, SessionMeta(PlatformId.BILIBILI, "123", 1000L))
        SubtitleStore.replace(sessionDir, listOf(SubtitleCue(500L, 1500L, "整场第一句", "Session Cue")))

        val clipWithoutSrt = File(sessionDir, "clip_001.mp4").apply { writeText("v1") }
        val clipWithSrt = File(sessionDir, "clip_002.mp4").apply { writeText("v2") }
        File(sessionDir, "clip_002.srt").writeText(formatSrt(listOf(SubtitleCue(0L, 800L, "切片专属字幕"))))
        val wholeMp4 = File(sessionDir, "session.mp4").apply { writeText("v3") }
        val wholeMkv = File(sessionDir, "session.mkv").apply { writeText("v4") }
        val wholeBurn = File(sessionDir, "session.danmaku.mp4").apply { writeText("v5") }

        assertFalse(isWholeSessionVideo(clipWithoutSrt))
        assertTrue(isWholeSessionVideo(wholeMp4))
        assertTrue(isWholeSessionVideo(wholeMkv))
        assertTrue(isWholeSessionVideo(wholeBurn))

        assertTrue("clip_001.mp4 无同名 srt 时必须返回空字幕", loadFileCues(clipWithoutSrt).isEmpty())
        assertEquals("切片专属字幕", loadFileCues(clipWithSrt).single().source)
        assertEquals("整场第一句", loadFileCues(wholeMp4).single().source)
        assertEquals("整场第一句", loadFileCues(wholeMkv).single().source)
        assertEquals("整场第一句", loadFileCues(wholeBurn).single().source)
    }

    @Test
    fun `醒目留言解析落盘分档与混合 ASS 导出全链路一致`() {
        val scJson = """
            {"cmd":"SUPER_CHAT_MESSAGE","data":{"uid":88,"price":100,"time":120,"message":"主播加油","user_info":{"uname":"老板"}}}
        """.trim()
        val parsed = DanmakuParser.parse(scJson, atMillis = 5_000L)
        assertTrue(parsed is Parsed.Item)
        val sc = (parsed as Parsed.Item).value
        assertEquals(DanmakuKind.SUPER_CHAT, sc.kind)
        assertEquals(100, sc.price)
        assertEquals(120_000L, sc.holdMillis)

        assertEquals(SuperChatLogic.BLUE_TIER, SuperChatLogic.tierColorsFor(30))
        assertEquals(SuperChatLogic.TEAL_TIER, SuperChatLogic.tierColorsFor(50))
        assertEquals(SuperChatLogic.GOLD_TIER, SuperChatLogic.tierColorsFor(100))
        assertEquals(SuperChatLogic.ORANGE_TIER, SuperChatLogic.tierColorsFor(500))
        assertEquals(SuperChatLogic.RED_TIER, SuperChatLogic.tierColorsFor(1000))

        val sessionDir = tempFolder.newFolder("sc_store")
        assertFalse(DanmakuStore.hasSuperChat(sessionDir))
        val store = DanmakuStore.open(sessionDir)
        store.append(DanmakuItem(1_000L, "普通弹幕", "A", 1L, DanmakuKind.CHAT))
        store.append(sc)
        store.finish()

        assertTrue(DanmakuStore.hasSuperChat(sessionDir))
        val loaded = DanmakuStore.read(sessionDir)
        assertEquals(120_000L, loaded[1].holdMillis)
        assertEquals(1, SuperChatLogic.activeSuperChats(loaded, 50_000L).size)
        assertTrue(SuperChatLogic.activeSuperChats(loaded, 130_000L).isEmpty())

        val combined = DanmakuExport.toCombinedAss(
            items = loaded,
            width = 1920,
            height = 1080,
            title = "SC 导出测试",
            includeNormal = true,
            includeSuperChat = true,
        )
        assertTrue(combined.contains("Style: SuperChatText"))
        assertTrue(combined.contains("普通弹幕"))
        assertTrue(combined.contains("老板"))
        assertTrue(combined.contains("1000电池"))
        assertTrue(combined.contains("主播加油"))

        val normalOnly = DanmakuExport.toCombinedAss(
            items = loaded,
            width = 1920,
            height = 1080,
            includeNormal = true,
            includeSuperChat = false,
        )
        assertTrue(normalOnly.contains("普通弹幕"))
        assertFalse(normalOnly.contains("主播加油"))
    }

    @Test
    fun `字幕样式配置编解码几何对齐与 styled ASS 生成对齐移动端`() {
        val clamped = SubtitleStyleConfig(
            posYPercent = 150,
            posXPercent = -10f,
            alignMode = SubtitleAlign.RIGHT,
            fontSizeSp = 40,
            textColorArgb = 0xFFFFEAA7L,
            bgOpacityPercent = 120,
            hasShadow = false,
        ).sanitized()
        assertEquals(100, clamped.posYPercent)
        assertEquals(0f, clamped.posXPercent!!, 0.001f)
        assertEquals(28, clamped.fontSizeSp)
        assertEquals(100, clamped.bgOpacityPercent)

        assertEquals(0, stepPosY(2, -5))
        assertEquals(12, stepFontSize(13, -5))
        assertTrue(formatStyleSummary(clamped).contains("Y轴 100%"))

        val cfg = MonitorConfig(
            subtitleStyle = SubtitleStyleConfig(
                posYPercent = 72,
                posXPercent = 35.5f,
                alignMode = SubtitleAlign.LEFT,
                fontSizeSp = 20,
                textColorArgb = 0xFF74B9FFL,
                bgOpacityPercent = 40,
                hasShadow = true,
            ),
        )
        val decoded = ConfigCodec.decodeConfig(ConfigCodec.encodeConfig(cfg))
        assertEquals(72, decoded.subtitleStyle.posYPercent)
        assertEquals(35.5f, decoded.subtitleStyle.posXPercent!!, 0.01f)
        assertEquals(SubtitleAlign.LEFT, decoded.subtitleStyle.alignMode)
        assertEquals(20, decoded.subtitleStyle.fontSizeSp)
        assertEquals(0xFF74B9FFL, decoded.subtitleStyle.textColorArgb)
        assertEquals(40, decoded.subtitleStyle.bgOpacityPercent)
        assertTrue(decoded.subtitleStyle.hasShadow)

        val placement = subtitlePlacement(1920, 1080, 120f, 30f, decoded.subtitleStyle)
        assertTrue(placement.scale > 5f)
        assertEquals(
            calculateSubtitleBoxX(1920, placement.width, SubtitleAlign.LEFT, 35.5f),
            placement.left,
            0.01f,
        )
        assertEquals(
            calculateSubtitleBoxY(1080, 72, placement.height),
            placement.top,
            0.01f,
        )

        val ass = formatStyledSubtitleAss(
            cues = listOf(SubtitleCue(1_000L, 3_500L, "Hello world", "你好世界")),
            width = 1920,
            height = 1080,
            style = decoded.subtitleStyle,
        )
        assertTrue(ass.contains("PlayResX: 1920"))
        assertTrue(ass.contains("\\pos("))
        assertTrue(ass.contains("Hello world\\N"))
        assertTrue(ass.contains("你好世界"))
    }

    @Test
    fun `媒体信息格式化函数覆盖横竖屏进度音量音频与弹幕统计`() {
        assertEquals("1920 × 1080 (16:9 横屏)", formatResolutionAndRatio(1920, 1080))
        assertEquals("720 × 1280 (9:16 竖屏)", formatResolutionAndRatio(720, 1280))
        assertEquals("解析中…", formatResolutionAndRatio(0, 0))
        assertEquals("00:30 / 02:00 (25%)", formatProgressStats(30_000L, 120_000L))
        assertEquals("单文件", formatSegmentStats(0, 1))
        assertEquals("第 2/4 段", formatSegmentStats(1, 4))
        assertEquals("静音", formatVolumeStats(0.8f, muted = true))
        assertEquals("75%", formatVolumeStats(0.75f, muted = false))
        assertEquals("开启 (42 条 · 75% · 半屏)", formatDanmakuStats(42, true, DanmakuOpacity.OPACITY_75, DanmakuArea.HALF))
        assertEquals("4.5 Mbps", formatBitrateStats(4_500_000))
        assertEquals("AAC · 48 kHz · 立体声", formatAudioTrackStats("aac", 48_000, 2))
        assertEquals("无音轨 / 未检出", formatAudioTrackStats("", 0, 0))
    }
}
