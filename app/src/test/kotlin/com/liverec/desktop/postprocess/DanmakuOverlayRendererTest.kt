package com.liverec.desktop.postprocess

import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.danmaku.DanmakuTrack
import com.liverec.desktop.danmaku.EmoteImages
import com.liverec.desktop.danmaku.EmoteSpec
import com.liverec.desktop.editing.Canvas
import com.liverec.desktop.editing.ExportPlan
import com.liverec.desktop.editing.ExportSlice
import com.liverec.desktop.editing.FilmExporter
import com.liverec.desktop.editing.FilmOutcome
import com.liverec.desktop.editing.SliceShape
import com.liverec.desktop.editing.buildExportArgs
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.ui.player.sliceDanmakuForClip
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DanmakuOverlayRendererTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `离屏渲染能把行内表情、房间大表情与SC卡片绘制到透明帧`() {
        val magentaUrl = "https://i0.hdslb.com/bfs/garb/test_magenta.png"
        val cyanUrl = "https://i0.hdslb.com/bfs/live/test_cyan.png"
        val magentaImg = makeSolidSkiaImage(64, 64, 0xFFFF00FF.toInt())
        val cyanImg = makeSolidSkiaImage(64, 64, 0xFF00FFFF.toInt())

        val items = listOf(
            DanmakuItem(
                atMillis = 1_000L,
                text = "哈哈[测试]收尾",
                user = "u1",
                uid = 1L,
                emotes = mapOf("[测试]" to EmoteSpec(magentaUrl, "[测试]")),
            ),
            DanmakuItem(
                atMillis = 1_500L,
                text = "害怕",
                user = "u2",
                uid = 2L,
                emotes = mapOf("害怕" to EmoteSpec(cyanUrl, "害怕")),
            ),
            DanmakuItem(
                atMillis = 1_000L,
                text = "醒目留言测试",
                user = "舰长",
                uid = 3L,
                kind = DanmakuKind.SUPER_CHAT,
                price = 50,
                holdMillis = 60_000L,
            ),
        )

        try {
            // 1. 不含 SC 时条带高度小于全高，空时刻返回 false
            DanmakuOverlayRenderer(
                videoWidth = 640,
                videoHeight = 360,
                items = items,
                emoteImages = mapOf(magentaUrl to magentaImg, cyanUrl to cyanImg),
                includeNormal = true,
                includeSuperChat = false,
            ).use { renderer ->
                assertTrue("仅顶部弹幕时条带高度应受限且为偶数", renderer.overlayHeight in 2..360 && renderer.overlayHeight % 2 == 0)
                assertFalse("开场无弹幕时应返回空帧标志", renderer.renderFrame(0L))

                // t=3500ms 时两条表情弹幕均在画面中部
                val pixels = renderer.snapshotPixels(3_500L)
                assertTrue("应绘制出洋红色行内表情像素", hasColorPixel(pixels, minR = 200, maxG = 40, minB = 200))
                assertTrue("应绘制出青色大表情像素", hasColorPixel(pixels, maxR = 40, minG = 200, minB = 200))
            }

            // 2. 含 SC 时覆盖全高，左下角存在非透明像素
            DanmakuOverlayRenderer(
                videoWidth = 640,
                videoHeight = 360,
                items = items,
                emoteImages = mapOf(magentaUrl to magentaImg, cyanUrl to cyanImg),
                includeNormal = false,
                includeSuperChat = true,
            ).use { renderer ->
                assertEquals(360, renderer.overlayHeight)
                val pixels = renderer.snapshotPixels(2_000L)
                assertTrue("左下角应绘制 SC 卡片像素", hasOpaquePixelInBottomLeft(pixels, 640, 360))
            }
        } finally {
            magentaImg.close()
            cyanImg.close()
        }
    }

    @Test
    fun `1080p硬压制中独立大表情与行内表情清晰放大且双轨占槽不与普通弹幕重叠也不越界`() {
        val inlineUrl = "https://i0.hdslb.com/bfs/garb/scale_inline.png"
        val bigUrl = "https://i0.hdslb.com/bfs/live/scale_big.png"
        val collapsedUrl = "https://i0.hdslb.com/bfs/live/scale_collapsed.png"

        // 2:1 横向高分辨率原图（200x100），验证缩放后保持 2:1 宽高比
        val inlineImg = makeSolidSkiaImage(200, 100, 0xFFFF00FF.toInt()) // 洋红
        val bigImg = makeSolidSkiaImage(200, 100, 0xFF00FFFF.toInt())    // 青色
        val collapsedImg = makeSolidSkiaImage(160, 160, 0xFFFFFF00.toInt()) // 黄色 1:1

        val items = listOf(
            // lane 0: 行内表情混排（高度 ~ 1.40 * 33 = 46.2px，宽度 ~ 92.4px）
            DanmakuItem(
                atMillis = 1_000L,
                text = "前[行内]后",
                user = "u1",
                uid = 1L,
                emotes = mapOf("[行内]" to EmoteSpec(inlineUrl, "[行内]")),
            ),
            // lane 1..2: 独立大表情（高度 ~ 2.40 * 33 = 79.2px，宽度 ~ 158.4px）
            DanmakuItem(
                atMillis = 1_000L,
                text = "大表情",
                user = "u2",
                uid = 2L,
                emotes = mapOf("大表情" to EmoteSpec(bigUrl, "大表情")),
            ),
            // lane 3: 同刻普通弹幕（必须被推到第 3 轨，不与第 1..2 轨的大表情纵向重叠）
            DanmakuItem(
                atMillis = 1_000L,
                text = "紧跟在后的普通弹幕",
                user = "u3",
                uid = 3L,
            ),
            // lane 4..5: 折叠大表情 (x3)
            DanmakuItem(
                atMillis = 1_000L,
                text = "好耶 (x3)",
                user = "u4",
                uid = 4L,
                emotes = mapOf("好耶" to EmoteSpec(collapsedUrl, "好耶")),
            ),
        )

        try {
            DanmakuOverlayRenderer(
                videoWidth = 1920,
                videoHeight = 1080,
                items = items,
                emoteImages = mapOf(
                    inlineUrl to inlineImg,
                    bigUrl to bigImg,
                    collapsedUrl to collapsedImg,
                ),
                includeNormal = true,
                includeSuperChat = false,
            ).use { renderer ->
                val track = renderer.track!!
                assertEquals(0, track.laneAt(0))
                assertEquals(1, track.laneAt(1))
                assertEquals(2, track.laneSpanAt(1))
                assertEquals(3, track.laneAt(2))
                assertEquals(4, track.laneAt(3))
                assertEquals(2, track.laneSpanAt(3))

                val pixels = renderer.snapshotPixels(4_000L)
                val fontSize = DanmakuLayout.fontSizeFor(1080).toFloat() // 33f

                val inlineBox = colorBoundingBox(
                    pixels, 1920, renderer.overlayHeight,
                    minR = 200, maxR = 255, minG = 0, maxG = 40, minB = 200, maxB = 255,
                )
                assertNotNull("应绘制出洋红色行内表情", inlineBox)
                val expectedInlineH = fontSize * DanmakuTrack.INLINE_EMOTE_HEIGHT_SCALE
                val expectedInlineW = expectedInlineH * 2f
                assertEquals(expectedInlineH, inlineBox!!.height.toFloat(), 2.5f)
                assertEquals(expectedInlineW, inlineBox.width.toFloat(), 2.5f)
                assertTrue("行内表情顶边不得越出 topMargin", inlineBox.minY >= fontSize.toInt() - 1)

                val bigBox = colorBoundingBox(
                    pixels, 1920, renderer.overlayHeight,
                    minR = 0, maxR = 40, minG = 200, maxG = 255, minB = 200, maxB = 255,
                )
                assertNotNull("应绘制出青色独立大表情", bigBox)
                val expectedBigH = fontSize * DanmakuTrack.STANDALONE_EMOTE_HEIGHT_SCALE
                val expectedBigW = expectedBigH * 2f
                assertEquals(expectedBigH, bigBox!!.height.toFloat(), 2.5f)
                assertEquals(expectedBigW, bigBox.width.toFloat(), 2.5f)
                assertTrue("独立大表情应处于行内表情下方，不纵向重叠", bigBox.minY > inlineBox.maxY)

                val collapsedBox = colorBoundingBox(
                    pixels, 1920, renderer.overlayHeight,
                    minR = 200, maxR = 255, minG = 200, maxG = 255, minB = 0, maxB = 40,
                )
                assertNotNull("应绘制出黄色折叠大表情", collapsedBox)
                assertEquals(expectedBigH, collapsedBox!!.height.toFloat(), 2.5f)
                assertEquals(expectedBigH, collapsedBox.width.toFloat(), 2.5f)
                assertTrue("折叠大表情底边不得超出叠层画布", collapsedBox.maxY < renderer.overlayHeight)

                // 第 3 轨普通弹幕位于大表情(lane 1..2)与折叠大表情(lane 4..5)之间，大表情区与折叠区纵向清晰分离
                val laneHeight = fontSize * DanmakuLayout.LANE_SPACING
                assertTrue(
                    "第 3 轨间距至少留出完整单轨高度防叠字",
                    collapsedBox.minY - bigBox.maxY >= laneHeight,
                )
            }
        } finally {
            inlineImg.close()
            bigImg.close()
            collapsedImg.close()
        }
    }

    @Test
    fun `切片弹幕截取保留切入前正在滚动的弹幕并正确映射SC时间`() {
        val items = listOf(
            DanmakuItem(atMillis = 1_000L, text = "太早已经离开屏幕", user = "u1", uid = 1L),
            DanmakuItem(atMillis = 10_000L - 3_000L, text = "切入时仍在屏中滚动", user = "u2", uid = 2L),
            DanmakuItem(atMillis = 12_000L, text = "区间内弹幕", user = "u3", uid = 3L),
            DanmakuItem(atMillis = 25_000L, text = "区间外弹幕", user = "u4", uid = 4L),
            DanmakuItem(
                atMillis = 5_000L,
                text = "跨起点的SC",
                user = "vip",
                uid = 5L,
                kind = DanmakuKind.SUPER_CHAT,
                price = 30,
                holdMillis = 30_000L,
            ),
            DanmakuItem(
                atMillis = 10_000L - 29_800L,
                text = "仅剩200ms的SC",
                user = "vip2",
                uid = 6L,
                kind = DanmakuKind.SUPER_CHAT,
                price = 30,
                holdMillis = 30_000L,
            ),
        )

        val sliced = sliceDanmakuForClip(
            danmaku = items,
            startMs = 10_000L,
            endMs = 20_000L,
            includeNormal = true,
            includeSuperChat = true,
        )

        val byText = sliced.associateBy { it.text }
        assertFalse("1s 的弹幕在 10s 时早已滚出（>8s），不应保留", "太早已经离开屏幕" in byText)
        assertEquals("7s 的弹幕在 10s 切入时应保留为 -3000ms 偏移", -3_000L, byText["切入时仍在屏中滚动"]?.atMillis)
        assertEquals(2_000L, byText["区间内弹幕"]?.atMillis)
        assertFalse("区间外弹幕不应保留", "区间外弹幕" in byText)
        assertEquals(0L, byText["跨起点的SC"]?.atMillis)
        assertEquals(10_000L, byText["跨起点的SC"]?.holdMillis)
        assertEquals("短剩余 SC 不应强行拉长到 1 秒", 200L, byText["仅剩200ms的SC"]?.holdMillis)

        // 验证 ASS 回退也能保留切入前已在屏中的负偏移弹幕（从 0:00:00.00 出现在屏幕中段）
        val ass = DanmakuExport.toCombinedAss(
            items = sliced,
            width = 1280,
            height = 720,
            includeNormal = true,
            includeSuperChat = true,
        )
        assertTrue("toCombinedAss 应保留切入时仍在屏滚动的弹幕", ass.contains("切入时仍在屏中滚动"))

        // 验证 SessionMediaTimeline.mapDanmakuToMedia 跨删段空洞重映射
        val timeline = MediaTimelineMap(
            spans = listOf(
                MediaTimelineSpan("seg0.flv", 0L, 10_000L, 0L, 10_000L),
                MediaTimelineSpan("seg2.flv", 20_000L, 30_000L, 10_000L, 20_000L),
            ),
        )
        val mapped = timeline.mapDanmakuToMedia(
            listOf(
                DanmakuItem(atMillis = 2_000L, text = "seg0", user = "u1", uid = 1L),
                DanmakuItem(atMillis = 15_000L, text = "deleted_gap", user = "u2", uid = 2L),
                DanmakuItem(atMillis = 24_000L, text = "seg2", user = "u3", uid = 3L),
            ),
        )
        assertEquals(listOf("seg0" to 2_000L, "seg2" to 14_000L), mapped.map { it.text to it.atMillis })
    }

    @Test
    fun `overlayBurnArgs 与 buildExportArgs 正确组装透明叠层输入参数`() {
        val overlayArgs = listOf(
            "-f", "rawvideo", "-pix_fmt", "bgra", "-video_size", "1280x720",
            "-framerate", "30", "-i", "tcp://127.0.0.1:45678",
        )
        val burnArgs = DanmakuBurnWorker.overlayBurnArgs(
            inputPath = "in.mp4",
            overlayInputArgs = overlayArgs,
            filterComplex = "[0:v][1:v]overlay=0:0:format=auto:alpha=premultiplied:eof_action=pass[vout]",
            encoderArgs = GpuEncoder.CPU.encoderArgs(),
            outputPath = "out.mp4.tmp",
        )
        assertTrue(burnArgs.contains("tcp://127.0.0.1:45678"))
        assertTrue(burnArgs.contains("alpha=premultiplied:eof_action=pass[vout]") || burnArgs.any { it.contains("alpha=premultiplied") })
        assertTrue(burnArgs.contains("-f") && burnArgs.contains("mp4"))

        val fakeVideo = tmp.newFile("slice.mp4")
        val plan = ExportPlan.Ready(
            slices = listOf(ExportSlice(fakeVideo, 0L, 5_000L, atMillis = 0L, isStill = false)),
            notes = emptyList(),
            filmMillis = 5_000L,
            estimatedBytes = 0L,
        )
        val exportArgs = buildExportArgs(
            plan = plan,
            shapes = listOf(SliceShape(1280, 720, 30.0, hasVideo = true, hasAudio = true)),
            canvas = Canvas(1280, 720, 30.0),
            encoder = GpuEncoder.CPU,
            output = File(tmp.root, "out.mp4.tmp"),
            filterScriptFile = File(tmp.root, "filters.txt"),
            overlayInputArgs = overlayArgs,
        )
        assertTrue("buildExportArgs 应包含叠层输入参数", exportArgs.contains("tcp://127.0.0.1:45678"))
    }

    @Test
    fun `真实 FFmpeg 端到端压制验证：B站表情图片真实烧录进 MP4 画面`() = runBlocking {
        val ffmpegBin = FFmpegEngine.resolveFfmpegPath()
        val ffmpegAvailable = runCatching {
            val p = ProcessBuilder(ffmpegBin, "-version").redirectErrorStream(true).start()
            p.inputStream.readBytes()
            p.waitFor() == 0
        }.getOrDefault(false)
        Assume.assumeTrue("本机未检测到可用 ffmpeg，跳过真实压制冒烟测试", ffmpegAvailable)

        val sessionDir = tmp.newFolder("real_burn_session")
        val baseMp4 = File(sessionDir, RecordingStorage.MP4_NAME)

        // 1. 用真实 FFmpeg 生成 3 秒纯黑 640x360@30fps 带静音轨基底 MP4
        val genOk = FFmpegEngine.execute(
            args = listOf(
                "-y",
                "-f", "lavfi", "-i", "color=c=black:s=640x360:r=30:d=3",
                "-f", "lavfi", "-i", "anullsrc=channel_layout=stereo:sample_rate=48000",
                "-t", "3",
                "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
                "-c:a", "aac",
                baseMp4.absolutePath,
            ),
            ffmpegBin = ffmpegBin,
            totalDurationMillis = 3_000L,
        )
        assertTrue("基底黑屏 MP4 生成失败", genOk && baseMp4.length() > 0L)

        // 2. 往默认表情缓存写入一张醒目纯洋红 64x64 PNG（无需访问外网）
        val testUrl = "https://i0.hdslb.com/bfs/live/test_burn_smoke_${System.nanoTime()}.png"
        val cacheDir = EmoteImages.defaultCacheDir().apply { mkdirs() }
        val cacheFile = File(cacheDir, EmoteImages.cacheName(testUrl))
        val magentaPng = makeSolidPngBytes(64, 64, 0xFFFF00FF.toInt())
        cacheFile.writeBytes(magentaPng)

        try {
            // 3. 写入带该表情的 danmaku.jsonl（t=0ms 出发，1.5s 时正好滚到画面中段）
            val store = DanmakuStore.open(sessionDir)
            store.append(
                DanmakuItem(
                    atMillis = 0L,
                    text = "测试[洋红表情]压制",
                    user = "tester",
                    uid = 1L,
                    emotes = mapOf("[洋红表情]" to EmoteSpec(testUrl, "[洋红表情]")),
                ),
            )
            store.finish()

            // 4. 测试 DanmakuBurnWorker 真实硬压制
            val burned = DanmakuBurnWorker.burnDanmaku(
                sessionDir = sessionDir,
                ffmpegBin = ffmpegBin,
                hwPreference = "none",
            )
            assertNotNull("DanmakuBurnWorker 压制失败", burned)
            assertTrue(burned!!.isFile && burned.length() > 0L)

            // 5. 抽取 t=1.5s 的成片静帧并校验洋红表情像素确实已被烧录进视频帧
            val framePng = File(tmp.root, "burned_frame.png")
            val extractOk = FFmpegEngine.execute(
                args = listOf(
                    "-y", "-ss", "1.5", "-i", burned.absolutePath,
                    "-vframes", "1", framePng.absolutePath,
                ),
                ffmpegBin = ffmpegBin,
            )
            assertTrue("抽帧失败", extractOk && framePng.isFile && framePng.length() > 0L)
            assertTrue(
                "压制后的 MP4 第 1.5s 帧中未检测到洋红色表情像素（说明表情未真正烧进视频）",
                decodedPngHasColor(framePng, minR = 170, maxG = 90, minB = 170),
            )

            // 6. 同时验证快捷切片 FilmExporter.export(..., burnDanmakuOverlay = ...)
            val clipOut = File(tmp.root, "clip_burned.mp4")
            val plan = ExportPlan.Ready(
                slices = listOf(ExportSlice(baseMp4, 0L, 3_000L, atMillis = 0L, isStill = false)),
                notes = emptyList(),
                filmMillis = 3_000L,
                estimatedBytes = 0L,
            )
            val outcome = FilmExporter.export(
                plan = plan,
                output = clipOut,
                ffmpegBin = ffmpegBin,
                hardwareAcceleration = "none",
                subtitleMode = "none",
                burnDanmakuOverlay = DanmakuOverlaySpec(
                    items = DanmakuStore.read(sessionDir),
                    includeNormal = true,
                    includeSuperChat = false,
                ),
            )
            assertTrue("FilmExporter 切片表情压制失败：$outcome", outcome is FilmOutcome.Done)
            val clipFramePng = File(tmp.root, "clip_frame.png")
            val clipExtractOk = FFmpegEngine.execute(
                args = listOf(
                    "-y", "-ss", "1.5", "-i", clipOut.absolutePath,
                    "-vframes", "1", clipFramePng.absolutePath,
                ),
                ffmpegBin = ffmpegBin,
            )
            assertTrue(clipExtractOk && clipFramePng.isFile)
            assertTrue(
                "切片压制后的 MP4 帧中未检测到洋红色表情像素",
                decodedPngHasColor(clipFramePng, minR = 170, maxG = 90, minB = 170),
            )
        } finally {
            runCatching { cacheFile.delete() }
        }
    }

    @Test
    fun `50元网页版SC硬压制渲染浅色顶栏圆形头像首字占位与实色边框`() {
        val faceUrl = "https://i0.hdslb.com/bfs/face/skia_sc_50.png"
        val avatarImg = makeSolidSkiaImage(64, 64, 0xFFFF00FF.toInt())
        val items = listOf(
            // 旧卡（无头像 URL -> 同色调首字圆形占位）
            DanmakuItem(
                atMillis = 1_000L,
                text = "30元首字圆形占位测试",
                user = "陈同学",
                uid = 10L,
                kind = DanmakuKind.SUPER_CHAT,
                price = 30,
                holdMillis = 60_000L,
            ),
            // 新卡（50 元 + 真实头像 URL -> #DBFFFD 顶栏 + 圆形裁切头像 + #427D9E 边框/正文）
            DanmakuItem(
                atMillis = 1_500L,
                text = "恭喜开播！这条50元SC测试网页版双行顶栏与白色正文两行折行省略效果到底长什么样子",
                user = "超级超级长用户名需要尾部省略显示测试",
                uid = 20L,
                kind = DanmakuKind.SUPER_CHAT,
                price = 50,
                holdMillis = 60_000L,
                userFaceUrl = faceUrl,
            ),
        )

        try {
            DanmakuOverlayRenderer(
                videoWidth = 1280,
                videoHeight = 720,
                items = items,
                emoteImages = emptyMap(),
                includeNormal = false,
                includeSuperChat = true,
                style = com.liverec.desktop.data.DanmakuStyleConfig(opacity = 1.0f),
                scAvatars = mapOf(faceUrl to avatarImg),
            ).use { renderer ->
                val pixels = renderer.snapshotPixels(2_000L)
                // 50 元浅色顶栏 #DBFFFD (R=219, G=255, B=253)
                assertTrue(
                    "应绘制出 50 元浅青色顶栏 #DBFFFD",
                    hasColorPixel(pixels, minR = 205, maxR = 232, minG = 242, maxG = 255, minB = 240, maxB = 255),
                )
                // 50 元底框及边框 #427D9E (R=66, G=125, B=158)
                assertTrue(
                    "应绘制出 50 元深青蓝底框/边框 #427D9E",
                    hasColorPixel(pixels, minR = 55, maxR = 80, minG = 112, maxG = 138, minB = 145, maxB = 172),
                )
                // 30 元浅蓝顶栏 #EDF5FF (R=237, G=245, B=255)
                assertTrue(
                    "应绘制出 30 元浅蓝顶栏 #EDF5FF",
                    hasColorPixel(pixels, minR = 225, maxR = 248, minG = 235, maxG = 252, minB = 245, maxB = 255),
                )
                // 圆形裁切后的洋红头像必须在左下卡片区域内出现且范围近似圆形直径（28px）
                val avatarBox = colorBoundingBox(
                    pixels, 1280, 720,
                    minR = 220, maxR = 255, minG = 0, maxG = 30, minB = 220, maxB = 255,
                )
                assertNotNull("应绘制出圆形头像", avatarBox)
                val expectedAvatarSize = DanmakuLayout.superChatMetricsFor(1280f, 720f).avatarSize
                assertEquals(expectedAvatarSize, avatarBox!!.width.toFloat(), 2.5f)
                assertEquals(expectedAvatarSize, avatarBox.height.toFloat(), 2.5f)
                // 验证矩形左上角点未被洋红方框铺满（证明是圆形裁切而非方形头像）
                val cornerIdx = (avatarBox.minY * 1280 + avatarBox.minX) * 4
                val cornerG = pixels[cornerIdx + 1].toInt() and 0xFF
                assertTrue("头像外接矩形角点应保留浅色顶栏底色而非洋红，实际 G=$cornerG", cornerG > 180)
            }
        } finally {
            avatarImg.close()
        }
    }

    private fun makeSolidPngBytes(width: Int, height: Int, argb: Int): ByteArray {
        val surface = Surface.makeRaster(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
        try {
            Paint().use { p ->
                p.color = argb
                surface.canvas.drawRect(Rect.makeWH(width.toFloat(), height.toFloat()), p)
            }
            surface.makeImageSnapshot().use { img ->
                return img.encodeToData(EncodedImageFormat.PNG)!!.bytes
            }
        } finally {
            surface.close()
        }
    }

    private fun makeSolidSkiaImage(width: Int, height: Int, argb: Int): SkiaImage =
        SkiaImage.makeFromEncoded(makeSolidPngBytes(width, height, argb))

    /** 检查 BGRA 像素缓冲中是否存在符合目标 RGB 阈值的非透明像素。 */
    private fun hasColorPixel(
        bgra: ByteArray,
        minR: Int = 0,
        maxR: Int = 255,
        minG: Int = 0,
        maxG: Int = 255,
        minB: Int = 0,
        maxB: Int = 255,
    ): Boolean {
        var i = 0
        while (i + 3 < bgra.size) {
            val b = bgra[i].toInt() and 0xFF
            val g = bgra[i + 1].toInt() and 0xFF
            val r = bgra[i + 2].toInt() and 0xFF
            val a = bgra[i + 3].toInt() and 0xFF
            if (a >= 200 && r in minR..maxR && g in minG..maxG && b in minB..maxB) {
                return true
            }
            i += 4
        }
        return false
    }

    private data class PixelBox(val minX: Int, val minY: Int, val maxX: Int, val maxY: Int) {
        val width: Int get() = maxX - minX + 1
        val height: Int get() = maxY - minY + 1
    }

    private fun colorBoundingBox(
        bgra: ByteArray,
        width: Int,
        height: Int,
        minR: Int,
        maxR: Int,
        minG: Int,
        maxG: Int,
        minB: Int,
        maxB: Int,
    ): PixelBox? {
        var minX = Int.MAX_VALUE
        var minY = Int.MAX_VALUE
        var maxX = Int.MIN_VALUE
        var maxY = Int.MIN_VALUE
        for (y in 0 until height) {
            for (x in 0 until width) {
                val idx = (y * width + x) * 4
                val b = bgra[idx].toInt() and 0xFF
                val g = bgra[idx + 1].toInt() and 0xFF
                val r = bgra[idx + 2].toInt() and 0xFF
                val a = bgra[idx + 3].toInt() and 0xFF
                if (a >= 200 && r in minR..maxR && g in minG..maxG && b in minB..maxB) {
                    if (x < minX) minX = x
                    if (y < minY) minY = y
                    if (x > maxX) maxX = x
                    if (y > maxY) maxY = y
                }
            }
        }
        return if (maxX >= minX) PixelBox(minX, minY, maxX, maxY) else null
    }

    private fun hasOpaquePixelInBottomLeft(bgra: ByteArray, width: Int, height: Int): Boolean {
        for (y in (height * 2 / 3) until height) {
            for (x in 0 until (width / 2)) {
                val idx = (y * width + x) * 4
                val a = bgra[idx + 3].toInt() and 0xFF
                if (a >= 150) return true
            }
        }
        return false
    }

    private fun decodedPngHasColor(
        file: File,
        minR: Int,
        maxG: Int,
        minB: Int,
    ): Boolean {
        val img = SkiaImage.makeFromEncoded(file.readBytes())
        try {
            val info = ImageInfo(img.width, img.height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)
            val bmp = org.jetbrains.skia.Bitmap().apply { allocPixels(info) }
            try {
                val canvas = org.jetbrains.skia.Canvas(bmp)
                try {
                    canvas.drawImage(img, 0f, 0f)
                } finally {
                    canvas.close()
                }
                val bytes = bmp.readPixels(info, img.width * 4, 0, 0)!!
                return hasColorPixel(bytes, minR = minR, maxG = maxG, minB = minB)
            } finally {
                bmp.close()
            }
        } finally {
            img.close()
        }
    }
}
