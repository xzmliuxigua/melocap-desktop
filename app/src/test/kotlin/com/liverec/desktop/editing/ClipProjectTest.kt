package com.liverec.desktop.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 剪辑工程的数据模型与时间线算术。
 *
 * 这些函数的错误全是**安静的**：算错一段的位置不会报错，只会让成片里画面错位。
 * 每一条边界都钉一个。
 */
class ClipProjectTest {

    private fun video(ref: String, inMs: Long, outMs: Long) =
        ClipSegment.Video(id = "v-$ref-$inMs", source = ClipSource.session(ref), range = ClipRange(inMs, outMs))

    private fun still(ref: String, durationMs: Long) =
        ClipSegment.Still(id = "s-$ref", source = ClipSource.file(ref), durationMillis = durationMs)

    @Test
    fun `次构造函数生成非空且不同的 id`() {
        // 曾经这两个次构造把 id 写死成 ""，于是素材选择器加进来的每一段都共用同一个
        // 空键 —— 时间线里 remember(segment.id) 互相串味，拖一块会连带另一块
        val a = ClipSegment.Video(ClipSource.session("s"), 0L, 1_000L)
        val b = ClipSegment.Video(ClipSource.session("s"), ClipRange(0L, 1_000L))
        val c = ClipSegment.Still(ClipSource.file("media/p.png"), 2_000L)
        assertTrue(a.id.isNotBlank())
        assertTrue(b.id.isNotBlank())
        assertTrue(c.id.isNotBlank())
        assertEquals(3, setOf(a.id, b.id, c.id).size)
    }

    @Test
    fun `sanitize 会给空 id 补一个新的`() {
        val blank = ClipSegment.Video("", ClipSource.session("s"), ClipRange(0L, 1_000L))
        val clean = sanitizeClipSegment(blank)!!
        assertTrue(clean.id.isNotBlank())
    }

    @Test
    fun `旧草稿里的空 id 读回来也不为空`() {
        val legacy = """
            {"version":1,"name":"x","segments":[
              {"id":"","type":"video","source":{"kind":"SESSION","ref":"s"},"inMillis":0,"outMillis":1000}
            ]}
        """.trimIndent()
        val decoded = decodeClipProject(legacy)!!
        assertEquals(1, decoded.segments.size)
        assertTrue(decoded.segments[0].id.isNotBlank())
    }

    @Test
    fun `编解码往返后 id 仍然非空`() {
        val original = ClipSegment.Video(ClipSource.session("s"), 0L, 1_000L)
        val decoded = decodeClipProject(encodeClipProject(ClipProject("x", listOf(original))))!!
        assertEquals(original.id, decoded.segments[0].id)
    }

    @Test
    fun `编解码往返保留每一段`() {
        val project = ClipProject(
            name = "开场三分钟",
            segments = listOf(
                video("bilibili_1/20260101_120000", 1000, 5000),
                still("media/20260101_120000_pic.png", 3000),
            ),
            createdAtMillis = 1_700_000_000_000,
            updatedAtMillis = 1_700_000_100_000,
        )

        val decoded = decodeClipProject(encodeClipProject(project))
        assertNotNull(decoded)
        assertEquals("开场三分钟", decoded!!.name)
        assertEquals(2, decoded.segments.size)
        assertEquals(4000L, decoded.segments[0].durationMillis)
        assertEquals(3000L, decoded.segments[1].durationMillis)
        assertEquals(7000L, decoded.durationMillis)
        assertTrue(decoded.segments[1] is ClipSegment.Still)
    }

    @Test
    fun `未来版本号拒绝读取`() {
        val future = """{"version":99,"name":"x","segments":[]}"""
        assertNull(decodeClipProject(future))
    }

    @Test
    fun `缺省 version 的旧草稿照样读得出来`() {
        val legacy = """{"name":"旧草稿","segments":[]}"""
        val decoded = decodeClipProject(legacy)
        assertNotNull(decoded)
        assertEquals("旧草稿", decoded!!.name)
    }

    @Test
    fun `已废弃的 audios 字段被安全忽略`() {
        val legacy = """
            {"version":1,"name":"x","segments":[],"audios":[{"ref":"a.mp3"}]}
        """.trimIndent()
        val decoded = decodeClipProject(legacy)
        assertNotNull(decoded)
        assertTrue(decoded!!.segments.isEmpty())
    }

    @Test
    fun `零长或倒置的视频段被丢弃`() {
        assertNull(sanitizeClipSegment(video("a", 5000, 5000)))
        assertNull(sanitizeClipSegment(video("a", 5000, 1000)))
    }

    @Test
    fun `负入点被夹到零`() {
        val clean = sanitizeClipSegment(video("a", -3000, 2000))
        assertNotNull(clean)
        assertEquals(0L, (clean as ClipSegment.Video).inMillis)
        assertEquals(2000L, clean.durationMillis)
    }

    @Test
    fun `图片时长被夹进合法区间`() {
        val tooShort = sanitizeClipSegment(still("p", 10)) as ClipSegment.Still
        assertEquals(ClipProject.MIN_STILL_MILLIS, tooShort.durationMillis)

        val tooLong = sanitizeClipSegment(still("p", 60L * 60L * 1000L)) as ClipSegment.Still
        assertEquals(ClipProject.MAX_STILL_MILLIS, tooLong.durationMillis)
    }

    @Test
    fun `clipOffsetOf 越界不抛异常`() {
        val segments = listOf(video("a", 0, 1000), video("b", 0, 2000))
        assertEquals(0L, clipOffsetOf(segments, -5))
        assertEquals(0L, clipOffsetOf(segments, 0))
        assertEquals(1000L, clipOffsetOf(segments, 1))
        assertEquals(3000L, clipOffsetOf(segments, 2))
        assertEquals(3000L, clipOffsetOf(segments, 99))
    }

    @Test
    fun `moveClipSegment 是插入而不是交换`() {
        val a = video("a", 0, 1000)
        val b = video("b", 0, 1000)
        val c = video("c", 0, 1000)
        val moved = moveClipSegment(listOf(a, b, c), 0, 2)
        assertEquals(listOf("b", "c", "a"), moved.map { (it as ClipSegment.Video).source.ref })
    }

    @Test
    fun `moveClipSegment 下标越界原样返回`() {
        val segments = listOf(video("a", 0, 1000), video("b", 0, 1000))
        assertEquals(segments, moveClipSegment(segments, -1, 0))
        assertEquals(segments, moveClipSegment(segments, 0, 5))
        assertEquals(segments, moveClipSegment(segments, 1, 1))
    }

    @Test
    fun `appendClipSegment 丢弃作废段`() {
        val base = listOf(video("a", 0, 1000))
        assertEquals(base, appendClipSegment(base, video("b", 500, 500)))
        assertEquals(2, appendClipSegment(base, video("b", 0, 1000)).size)
    }

    @Test
    fun `cleanProjectName 抹平换行并截断`() {
        val cleaned = cleanProjectName("  第一\n第二\t\t章  ")
        assertEquals("第一 第二 章", cleaned)
        assertEquals(ClipProject.MAX_NAME_LENGTH, cleanProjectName("x".repeat(200)).length)
    }

    @Test
    fun `读不懂的内容返回 null 而不是空工程`() {
        assertNull(decodeClipProject(null))
        assertNull(decodeClipProject(""))
        assertNull(decodeClipProject("not json"))
        assertFalse(decodeClipProject("") is ClipProject)
    }

    @Test
    fun `视频音量静音与倍速支持范围夹断与输出时长换算`() {
        val fast = ClipSegment.Video(
            id = "v-fast",
            source = ClipSource.session("s"),
            range = ClipRange(0L, 10_000L),
            volume = 3.5f,
            muted = true,
            speed = 2.0f,
        )
        assertEquals(10_000L, fast.sourceDurationMillis)
        assertEquals(5_000L, fast.durationMillis)

        val clean = sanitizeClipSegment(fast) as ClipSegment.Video
        assertEquals(2.0f, clean.volume, 0.0001f)
        assertTrue(clean.muted)
        assertEquals(2.0f, clean.speed, 0.0001f)

        val slow = sanitizeClipSegment(
            ClipSegment.Video(
                id = "v-slow",
                source = ClipSource.session("s"),
                range = ClipRange(0L, 1_000L),
                volume = -2f,
                speed = 0.05f,
            ),
        ) as ClipSegment.Video
        assertEquals(0f, slow.volume, 0.0001f)
        assertEquals(0.25f, slow.speed, 0.0001f)
        assertEquals(4_000L, slow.durationMillis)
    }

    @Test
    fun `音量静音倍速仅在非默认值时序列化并向后兼容旧版 v1 草稿`() {
        val defaultSeg = ClipSegment.Video(id = "v1", source = ClipSource.session("s"), range = ClipRange(0L, 2_000L))
        val defaultJson = encodeClipProject(ClipProject("默认", listOf(defaultSeg)))
        assertFalse("默认值不应污染 JSON", defaultJson.contains("\"volume\"") || defaultJson.contains("\"muted\"") || defaultJson.contains("\"speed\""))

        val customSeg = ClipSegment.Video(
            id = "v2",
            source = ClipSource.session("s"),
            range = ClipRange(1_000L, 9_000L),
            volume = 1.4f,
            muted = true,
            speed = 2.0f,
        )
        val decoded = decodeClipProject(encodeClipProject(ClipProject("自定义", listOf(customSeg))))!!
        val restored = decoded.segments.single() as ClipSegment.Video
        assertEquals(1.4f, restored.volume, 0.001f)
        assertTrue(restored.muted)
        assertEquals(2.0f, restored.speed, 0.001f)
        assertEquals(4_000L, restored.durationMillis)
    }

    @Test
    fun `淡入淡出与独立音频轨序列化及比例缩放归一化`() {
        val scaled = sanitizeFadePair(fadeInMillis = 3_000L, fadeOutMillis = 3_000L, durationMillis = 4_000L)
        assertEquals(2_000L to 2_000L, scaled)

        val videoSeg = ClipSegment.Video(
            id = "vf",
            source = ClipSource.session("s"),
            range = ClipRange(0L, 10_000L),
            fadeInMillis = 1_000L,
            fadeOutMillis = 1_500L,
            audioFadeInMillis = 500L,
            audioFadeOutMillis = 2_000L,
        )
        val audioSeg = ClipAudioSegment(
            id = "bgm-1",
            source = ClipSource.file("media/bgm.mp3"),
            range = ClipRange(0L, 20_000L),
            startAtMillis = 1_000L,
            volume = 0.6f,
            muted = false,
            fadeInMillis = 1_000L,
            fadeOutMillis = 3_000L,
            disabled = false,
        )
        val encoded = encodeClipProject(ClipProject("含音频轨", listOf(videoSeg), audioSegments = listOf(audioSeg)))
        assertTrue(encoded.contains("\"audioSegments\""))
        assertFalse("不得复用已废弃的 audios 键", encoded.contains("\"audios\""))
        val decoded = checkNotNull(decodeClipProject(encoded))
        val rv = decoded.segments.single() as ClipSegment.Video
        assertEquals(1_000L, rv.fadeInMillis)
        assertEquals(1_500L, rv.fadeOutMillis)
        assertEquals(500L, rv.audioFadeInMillis)
        assertEquals(2_000L, rv.audioFadeOutMillis)
        val ra = decoded.audioSegments.single()
        assertEquals("bgm-1", ra.id)
        assertEquals(1_000L, ra.startAtMillis)
        assertEquals(0.6f, ra.volume, 0.001f)
        assertEquals(1_000L, ra.fadeInMillis)
        assertEquals(3_000L, ra.fadeOutMillis)
    }

    @Test
    fun `草稿画幅规格与视图状态持久化且解析尺寸恒为偶数`() {
        val portrait = resolveCanvasDimensions(
            baseWidth = 1920,
            baseHeight = 1080,
            baseFps = 30.0,
            settings = ClipCanvasSettings(
                aspectRatio = ClipAspectRatio.PORTRAIT_9_16,
                resolution = ClipResolutionPreset.P1080,
                fps = ClipFpsPreset.FPS60,
                quality = ClipExportQuality.ULTRA,
            ),
        )
        assertEquals(1080, portrait.width)
        assertEquals(1920, portrait.height)
        assertEquals(60.0, portrait.fps, 0.001)

        val square = resolveCanvasDimensions(
            baseWidth = 1920,
            baseHeight = 1080,
            baseFps = 30.0,
            settings = ClipCanvasSettings(aspectRatio = ClipAspectRatio.SQUARE_1_1),
        )
        assertEquals(1080, square.width)
        assertEquals(1080, square.height)

        val proj = ClipProject(
            name = "状态持久化",
            canvasSettings = ClipCanvasSettings(
                aspectRatio = ClipAspectRatio.PORTRAIT_9_16,
                resolution = ClipResolutionPreset.P720,
                fps = ClipFpsPreset.FPS24,
                quality = ClipExportQuality.HIGH,
            ),
            editorState = ClipEditorSessionState(
                markInMillis = 2_000L,
                markOutMillis = 9_000L,
                exportMarkedRangeOnly = true,
                mainTrackMuted = true,
                mainTrackLocked = true,
                subtitleTrackLocked = true,
                showSubtitles = false,
                showDanmaku = false,
                showGiftHighlights = true,
                subtitleMode = "burn",
                hardwareAcceleration = "nvenc",
                burnDanmaku = true,
                includeNormalDanmaku = false,
                includeSuperChat = true,
                burnGiftBanners = true,
            ),
        )
        val decoded = checkNotNull(decodeClipProject(encodeClipProject(proj)))
        assertEquals(proj.canvasSettings, decoded.canvasSettings)
        assertEquals(proj.editorState, decoded.editorState)
    }

    @Test
    fun `画面变换与基础调色默认不落盘且非默认值往返保真与分割保留`() {
        val defaultSeg = ClipSegment.Video(
            id = "v-def",
            source = ClipSource.session("s"),
            range = ClipRange(0L, 10_000L),
        )
        val defaultJson = encodeClipProject(ClipProject("默认", listOf(defaultSeg)))
        assertFalse("默认变换不应写入 JSON", defaultJson.contains("\"transform\""))
        assertFalse("默认调色不应写入 JSON", defaultJson.contains("\"colorAdjust\""))

        val t = ClipTransformSettings(
            scale = 1.5f,
            offsetX = 0.25f,
            offsetY = -0.1f,
            rotationDeg = 90f,
            flipH = true,
            flipV = false,
            opacity = 0.7f,
            backgroundMode = ClipBackgroundMode.BLUR,
        )
        val c = ClipColorAdjust(
            brightness = 0.2f,
            contrast = 0.3f,
            saturation = -0.4f,
            temperature = 0.5f,
            sharpen = 0.6f,
        )
        val editedVideo = defaultSeg.copy(id = "v-edit", transform = t, colorAdjust = c)
        val editedStill = ClipSegment.Still(
            id = "i-edit",
            source = ClipSource.file("a.png"),
            durationMillis = 4_000L,
            transform = t,
            colorAdjust = c,
        )
        val decoded = checkNotNull(decodeClipProject(encodeClipProject(ClipProject("变换调色", listOf(editedVideo, editedStill)))))
        val dv = decoded.segments[0] as ClipSegment.Video
        val ds = decoded.segments[1] as ClipSegment.Still
        assertEquals(t, dv.transform)
        assertEquals(c, dv.colorAdjust)
        assertEquals(t, ds.transform)
        assertEquals(c, ds.colorAdjust)

        val (v1, v2) = checkNotNull(splitSegment(editedVideo, 4_000L))
        assertEquals(t, (v1 as ClipSegment.Video).transform)
        assertEquals(c, v1.colorAdjust)
        assertEquals(t, (v2 as ClipSegment.Video).transform)
        assertEquals(c, v2.colorAdjust)

        val (s1, s2) = checkNotNull(splitSegment(editedStill, 2_000L))
        assertEquals(t, (s1 as ClipSegment.Still).transform)
        assertEquals(c, s1.colorAdjust)
        assertEquals(t, (s2 as ClipSegment.Still).transform)
        assertEquals(c, s2.colorAdjust)

        // NaN 与越界钳位保护
        val clamped = sanitizeClipTransform(
            ClipTransformSettings(scale = Float.NaN, offsetX = 5f, rotationDeg = -999f, opacity = -2f),
        )
        assertEquals(1f, clamped.scale, 0.0001f)
        assertEquals(1f, clamped.offsetX, 0.0001f)
        assertEquals(-180f, clamped.rotationDeg, 0.001f)
        assertEquals(0f, clamped.opacity, 0.0001f)
    }

    @Test
    fun `片段转场默认不落盘且往返保真与分割仅保留在后半段`() {
        val base = ClipSegment.Video(id = "v0", source = ClipSource.session("s"), range = ClipRange(0L, 10_000L))
        assertFalse(encodeClipProject(ClipProject("无转场", listOf(base))).contains("transitionOut"))

        val tr = ClipTransition(ClipTransitionType.CIRCLE_OPEN, 800L)
        val withTr = base.copy(transitionOut = tr)
        val decoded = checkNotNull(decodeClipProject(encodeClipProject(ClipProject("有转场", listOf(withTr)))))
        assertEquals(tr, (decoded.segments.single() as ClipSegment.Video).transitionOut)

        val (first, second) = checkNotNull(splitSegment(withTr, 4_000L))
        assertNull((first as ClipSegment.Video).transitionOut)
        assertEquals(tr, (second as ClipSegment.Video).transitionOut)

        val shortNext = ClipSegment.Still(id = "s1", source = ClipSource.file("a.png"), durationMillis = 1_000L)
        assertEquals(500L, effectiveTransitionBetween(withTr, shortNext)?.durationMillis)
        assertNull(effectiveTransitionBetween(withTr, shortNext.copy(disabled = true)))
    }

    @Test
    fun `自由文字画中画与标记默认不落盘且往返保真与ASS生成正确`() {
        val emptyJson = encodeClipProject(ClipProject("空叠加"))
        assertFalse(emptyJson.contains("textOverlays"))
        assertFalse(emptyJson.contains("pipOverlays"))
        assertFalse(emptyJson.contains("markers"))

        val txt = ClipTextOverlay(id = "t1", text = "测试水印", startAtMillis = 1_000L, durationMillis = 4_000L, posX = 0.5f, posY = 0.1f, fontSize = 48, colorHex = "#FFE066", bgAlpha = 0.5f)
        val pip = ClipPipOverlay(id = "p1", source = ClipSource.file("media/logo.png"), startAtMillis = 500L, durationMillis = 3_000L, posX = 0.8f, posY = 0.2f, scale = 0.25f, opacity = 0.9f)
        val m = ClipMarker(id = "m1", atMillis = 2_500L, label = "高能点")
        val proj = ClipProject("含叠加", textOverlays = listOf(txt), pipOverlays = listOf(pip), markers = listOf(m))
        val decoded = checkNotNull(decodeClipProject(encodeClipProject(proj)))
        assertEquals(listOf(txt), decoded.textOverlays)
        assertEquals(listOf(pip), decoded.pipOverlays)
        assertEquals(listOf(m), decoded.markers)

        val ass = formatTextOverlaysAss(listOf(txt), 1920, 1080, 10_000L)
        assertTrue("ASS 应包含 Dialogue 与文字内容：$ass", ass.contains("Dialogue:") && ass.contains("测试水印"))
        assertTrue("ASS 应包含位置坐标 pos(960,108)：$ass", ass.contains("\\pos(960,108)"))
        assertTrue("ASS 应包含正确 BGR 颜色与结尾 &：$ass", ass.contains("\\1c&H66E0FF&\\3c&H000000&\\3a&H80&"))

        val noBgMulti = txt.copy(text = "第一行\n第二行", bgAlpha = 0f)
        val assNoBg = formatTextOverlaysAss(listOf(noBgMulti), 1920, 1080, 10_000L)
        assertTrue("无底色必须走 BorderStyle=1 的 FreeText 样式：$assNoBg", assNoBg.contains(",1,2.5,0,5,0,0,0,1"))
        assertTrue("多行换行应保留为 \\N：$assNoBg", assNoBg.contains("第一行\\N第二行"))
    }
}
