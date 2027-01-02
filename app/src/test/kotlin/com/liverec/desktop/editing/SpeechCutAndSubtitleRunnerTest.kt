package com.liverec.desktop.editing

import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.postprocess.FFmpegEngine
import com.liverec.desktop.translate.AudioVadSegmenter
import com.liverec.desktop.translate.BuiltInSubtitleRuntime
import com.liverec.desktop.translate.SubtitleCue
import com.liverec.desktop.translate.SubtitleStore
import com.liverec.desktop.translate.readSubtitleJsonl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class SpeechCutAndSubtitleRunnerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // ───────────────────── 1. SpeechCutLogic: 停顿胶囊构建 ─────────────────────

    @Test
    fun `构建文档按时间排序并生成片头句间片尾停顿胶囊`() {
        val cues = listOf(
            SubtitleCue(8_000L, 10_000L, "第三句"),
            SubtitleCue(2_000L, 4_000L, "第一句"),
            SubtitleCue(4_400L, 5_500L, "第二句"), // 仅间隔 400ms < 600ms，不生成停顿
        )
        val doc = buildSpeechCutDocument(
            cues = cues,
            totalDurationMillis = 12_500L,
            options = SpeechCutOptions(minPauseMillis = 600L),
        )

        assertEquals(12_500L, doc.totalDurationMillis)
        assertEquals(6, doc.entries.size)

        val p0 = doc.entries[0] as SpeechCutEntry.Pause
        assertEquals(0L, p0.startMillis)
        assertEquals(2_000L, p0.endMillis)
        assertEquals("[...2.0s]", p0.formatLabel())

        val u0 = doc.entries[1] as SpeechCutEntry.Utterance
        assertEquals("第一句", u0.text)

        val u1 = doc.entries[2] as SpeechCutEntry.Utterance
        assertEquals("第二句", u1.text)

        val p1 = doc.entries[3] as SpeechCutEntry.Pause
        assertEquals(5_500L, p1.startMillis)
        assertEquals(8_000L, p1.endMillis)
        assertEquals("[...2.5s]", p1.formatLabel())

        val u2 = doc.entries[4] as SpeechCutEntry.Utterance
        assertEquals("第三句", u2.text)

        val p2 = doc.entries[5] as SpeechCutEntry.Pause
        assertEquals(10_000L, p2.startMillis)
        assertEquals(12_500L, p2.endMillis)

        // 停顿胶囊格式化验证（对齐剪映示例）
        assertEquals("[...1.2s]", formatSpeechPauseLabel(1_200L))
        assertEquals("[...33.9s]", formatSpeechPauseLabel(33_900L))
    }

    @Test
    fun `重叠字幕不产生负时长停顿且空字幕不生成静音停顿`() {
        val overlapping = listOf(
            SubtitleCue(1_000L, 4_000L, "A"),
            SubtitleCue(2_500L, 3_500L, "B"),
            SubtitleCue(4_100L, 5_000L, "C"),
        )
        val doc = buildSpeechCutDocument(overlapping, totalDurationMillis = 5_000L)
        assertEquals(1, doc.pauses.size)
        assertEquals(0L, doc.pauses.single().startMillis)
        assertEquals(1_000L, doc.pauses.single().endMillis)

        val emptyDoc = buildSpeechCutDocument(emptyList(), totalDurationMillis = 3_000L)
        assertTrue(emptyDoc.entries.isEmpty())
        assertTrue(emptyDoc.utterances.isEmpty())
    }

    // ───────────────────── 2. SpeechCutLogic: 水词、短卡壳与重复检测 ─────────────────────

    @Test
    fun `智能识别中英文水词拉长语气词自定义水词与短卡壳且不误杀正文`() {
        val cues = listOf(
            SubtitleCue(0L, 500L, "嗯…"),
            SubtitleCue(600L, 1_300L, "呃，那个，就是"),
            SubtitleCue(1_400L, 2_000L, "emmmmm"),
            SubtitleCue(2_100L, 2_800L, "um, like, you know"),
            SubtitleCue(2_900L, 3_500L, "家人们，嗯"),
            SubtitleCue(3_600L, 4_200L, "我我我"),
            SubtitleCue(4_300L, 5_000L, "呃，这…"),
            SubtitleCue(5_500L, 7_500L, "我其实很喜欢那个方案"),
            SubtitleCue(7_800L, 9_500L, "I really like this brother"),
            SubtitleCue(9_800L, 10_500L, "谢谢"),
        )
        val doc = buildSpeechCutDocument(
            cues = cues,
            totalDurationMillis = 11_000L,
            options = SpeechCutOptions(
                customFillerWords = listOf("家人们", "bro"),
                detectRepeats = false,
            ),
        )
        val byText = doc.utterances.associateBy { it.text }

        // 应命中水词 / 短卡壳
        listOf("嗯…", "呃，那个，就是", "emmmmm", "um, like, you know", "家人们，嗯", "我我我", "呃，这…").forEach { txt ->
            val u = byText.getValue(txt)
            assertTrue("期望识别为水词：$txt", u.isFiller)
            assertFalse("期望带 fillerReason：$txt", u.fillerReason.isNullOrBlank())
        }
        assertTrue(byText.getValue("家人们，嗯").fillerReason!!.contains("自定义水词"))

        // 不应误杀正常表达
        listOf("我其实很喜欢那个方案", "I really like this brother", "谢谢").forEach { txt ->
            val u = byText.getValue(txt)
            assertFalse("正常句子不应误判为水词：$txt (reason=${u.fillerReason})", u.isFiller)
        }
    }

    @Test
    fun `检测四秒内重复句与口吃重说前缀并遵守英文单词边界与开关`() {
        val cues = listOf(
            // 重复句
            SubtitleCue(0L, 1_000L, "大家好！"),
            SubtitleCue(1_500L, 2_500L, "大家好"),
            // 口吃前缀（中间夹了一个短语气词）
            SubtitleCue(3_000L, 3_800L, "今天我们"),
            SubtitleCue(3_900L, 4_200L, "呃"),
            SubtitleCue(4_500L, 6_500L, "今天我们来聊聊剪口播"),
            // 超过 4 秒的相同句不算口吃重复
            SubtitleCue(12_000L, 13_000L, "感谢观看"),
            SubtitleCue(18_500L, 19_500L, "感谢观看"),
            // 英文前缀单词边界防误杀："we" 不应匹配 "weather"
            SubtitleCue(20_000L, 20_600L, "we"),
            SubtitleCue(20_800L, 22_000L, "weather is nice today"),
            // 英文合法重说前缀："today we" -> "today we build it"
            SubtitleCue(23_000L, 23_700L, "Today we"),
            SubtitleCue(24_000L, 26_000L, "today we build it together"),
        )

        val doc = buildSpeechCutDocument(cues, totalDurationMillis = 27_000L)
        val u = doc.utterances

        assertTrue("首条重复句应标 isRepeat", u[0].isRepeat)
        assertFalse("保留后一条完整重复句", u[1].isRepeat)
        assertTrue("重说前缀应标 isRepeat", u[2].isRepeat)
        assertTrue("夹在中间的呃应标 isFiller", u[3].isFiller)
        assertFalse("完整后句不应标 isRepeat", u[4].isRepeat)
        assertFalse("超过4秒不应标 isRepeat", u[5].isRepeat)
        assertFalse("超过4秒不应标 isRepeat", u[6].isRepeat)
        assertFalse("we 不应误判为 weather 前缀", u[7].isRepeat)
        assertTrue("英文合法重说前缀应标 isRepeat", u[9].isRepeat)
        assertFalse(u[10].isRepeat)

        // 关闭 detectRepeats 后不应标记任何 isRepeat
        val disabled = buildSpeechCutDocument(
            cues = cues,
            totalDurationMillis = 27_000L,
            options = SpeechCutOptions(detectRepeats = false),
        )
        assertTrue(disabled.utterances.none { it.isRepeat })
    }

    // ───────────────────── 3. SpeechCutLogic: 关键词搜索与区间收集 ─────────────────────

    @Test
    fun `关键词搜索忽略大小写并同时匹配原文与译文`() {
        val cues = listOf(
            SubtitleCue(0L, 2_000L, "This Omega Solid Day", "欧米伽稳固之日"),
            SubtitleCue(2_500L, 4_500L, "因为我可以做你的伞", "Because I can be your umbrella"),
            SubtitleCue(5_000L, 6_000L, "你好世界"),
        )
        val doc = buildSpeechCutDocument(cues, totalDurationMillis = 6_000L)

        val hitEn = searchSpeechCut(doc, "OMEGA")
        assertEquals(listOf(doc.utterances[0].id), hitEn)

        val hitTrans = searchSpeechCut(doc, "UMBRELLA")
        assertEquals(listOf(doc.utterances[1].id), hitTrans)

        val hitCn = searchSpeechCut(doc, "欧米伽")
        assertEquals(listOf(doc.utterances[0].id), hitCn)

        assertTrue(searchSpeechCut(doc, "   ").isEmpty())

        // 验证 includeDeleted 过滤
        val marked = doc.toggleDeleted(doc.utterances[0].id)
        assertEquals(listOf(doc.utterances[0].id), searchSpeechCut(marked, "omega", includeDeleted = true))
        assertTrue(searchSpeechCut(marked, "omega", includeDeleted = false).isEmpty())
    }

    @Test
    fun `一键收集静音区间自动留白防切秃并正确合并区间`() {
        val cues = listOf(
            SubtitleCue(2_000L, 4_000L, "第一句"),
            SubtitleCue(6_000L, 8_000L, "嗯"),
            SubtitleCue(8_200L, 9_000L, "第二句"),
        )
        val options = SpeechCutOptions(minPauseMillis = 600L, keepPausePaddingMillis = 120L)
        val doc = buildSpeechCutDocument(cues, totalDurationMillis = 11_000L, options = options)

        val silenceCuts = collectSilenceCutRanges(doc, options)
        // 片头 [0, 2000] 留右端 120ms -> [0, 1880]
        // 句间 [4000, 6000] 两端各留 60ms -> [4060, 5940]
        // 片尾 [9000, 11000] 留左端 120ms -> [9120, 11000]
        assertEquals(
            listOf(
                ClipRange(0L, 1_880L),
                ClipRange(4_060L, 5_940L),
                ClipRange(9_120L, 11_000L),
            ),
            silenceCuts,
        )

        val fillerCuts = collectFillerCutRanges(doc)
        assertEquals(listOf(ClipRange(6_000L, 8_000L)), fillerCuts)

        val merged = mergeCutRanges(
            listOf(
                ClipRange(5_000L, 7_000L),
                ClipRange(1_000L, 3_000L),
                ClipRange(3_000L, 4_000L),
                ClipRange(6_500L, 8_000L),
                ClipRange(9_000L, 9_000L), // 无效零长
            ),
        )
        assertEquals(listOf(ClipRange(1_000L, 4_000L), ClipRange(5_000L, 8_000L)), merged)
    }

    // ───────────────────── 4. SpeechCutLogic: 时间线非破坏性删减/拆分/前移 ─────────────────────

    @Test
    fun `一倍与二倍速下多段拆分删除留白保护且不破坏未受影响片段`() {
        val srcA = ClipSource.session("room/segA")
        val srcB = ClipSource.file("media/fast.mp4")
        val srcC = ClipSource.file("media/still.png")
        val srcD = ClipSource.session("room/untouched")

        val segA = ClipSegment.Video(id = "seg-a", source = srcA, range = ClipRange(1_000L, 11_000L), volume = 0.8f, speed = 1f) // [0, 10000)
        val segB = ClipSegment.Video(id = "seg-b", source = srcB, range = ClipRange(2_000L, 12_000L), muted = true, speed = 2f) // [10000, 15000)
        val segC = ClipSegment.Still(id = "seg-c", source = srcC, durationMillis = 3_000L) // [15000, 18000)
        val segD = ClipSegment.Video(id = "seg-d", source = srcD, range = ClipRange(0L, 4_000L), speed = 1f) // [18000, 22000)

        val cuts = listOf(
            ClipRange(2_000L, 4_000L), // 在 segA 内部删 2s -> 拆成两段 [1000..3000] 和 [5000..11000]
            ClipRange(11_000L, 12_500L), // 在 2x segB 内部删 1.5s -> 素材删 3s，拆成 [2000..4000] 和 [7000..12000]
            ClipRange(16_000L, 17_000L), // 在 segC 静止图删 1s -> 剩余 2s (>= 1000ms)
        )

        val out = applySpeechCutToSegments(listOf(segA, segB, segC, segD), cuts)
        assertEquals(6, out.size)

        val a1 = out[0] as ClipSegment.Video
        val a2 = out[1] as ClipSegment.Video
        assertEquals(ClipRange(1_000L, 3_000L), a1.range)
        assertEquals(ClipRange(5_000L, 11_000L), a2.range)
        assertEquals(0.8f, a1.volume, 0.0001f)
        assertEquals(0.8f, a2.volume, 0.0001f)
        assertNotEquals("拆分后两段 ID 必须唯一", a1.id, a2.id)

        val b1 = out[2] as ClipSegment.Video
        val b2 = out[3] as ClipSegment.Video
        assertEquals(ClipRange(2_000L, 4_000L), b1.range)
        assertEquals(ClipRange(7_000L, 12_000L), b2.range)
        assertEquals(2f, b1.speed, 0.0001f)
        assertTrue(b1.muted && b2.muted)
        assertEquals(1_000L, b1.durationMillis)
        assertEquals(2_500L, b2.durationMillis)
        assertNotEquals(b1.id, b2.id)

        val c1 = out[4] as ClipSegment.Still
        assertEquals("seg-c", c1.id)
        assertEquals(2_000L, c1.durationMillis)

        // 未受影响的 segD 必须原样保留（含 ID）
        assertEquals(segD, out[5])
        assertEquals(22_000L - 2_000L - 1_500L - 1_000L, totalDurationMs(out))
    }

    @Test
    fun `极短残片受MIN_VIDEO_MILLIS与MIN_STILL_MILLIS下限保护并支持半倍速与边界拆分`() {
        val src = ClipSource.file("media/v.mp4")
        val img = ClipSource.file("media/p.png")

        // 0.5x 慢速段：源 [1000, 5000] -> 输出 8000ms
        val slow = ClipSegment.Video(id = "slow", source = src, range = ClipRange(1_000L, 5_000L), speed = 0.5f)
        val cutSlow = applySpeechCutToSegments(listOf(slow), listOf(ClipRange(2_000L, 4_000L)))
        assertEquals(2, cutSlow.size)
        assertEquals(ClipRange(1_000L, 2_000L), (cutSlow[0] as ClipSegment.Video).range)
        assertEquals(ClipRange(3_000L, 5_000L), (cutSlow[1] as ClipSegment.Video).range)
        assertEquals(6_000L, totalDurationMs(cutSlow))

        // 裁切后只剩 60ms (< MIN_VIDEO_MILLIS = 100ms) -> 自动丢弃残片
        val tinyVideo = ClipSegment.Video(id = "v1", source = src, range = ClipRange(0L, 2_000L))
        val tinyStill = ClipSegment.Still(id = "s1", source = img, durationMillis = 1_500L)
        val cleaned = applySpeechCutToSegments(
            segments = listOf(tinyVideo, tinyStill),
            cutRanges = listOf(ClipRange(60L, 2_800L)), // 视频留 60ms (<100ms)，图片留 700ms (<1000ms)
        )
        assertTrue("低于最短下限的残片应全部裁除", cleaned.isEmpty())

        // 口播边界拆分
        val twoX = ClipSegment.Video(id = "fast", source = src, range = ClipRange(0L, 10_000L), speed = 2f)
        val split = splitSegmentsAtSpeechBoundary(listOf(twoX), 1_500L)
        assertEquals(2, split.size)
        assertEquals(ClipRange(0L, 3_000L), (split[0] as ClipSegment.Video).range)
        assertEquals(ClipRange(3_000L, 10_000L), (split[1] as ClipSegment.Video).range)

        // 切点离边缘不足 MIN_VIDEO_MILLIS 时原样返回
        val unchanged = splitSegmentsAtSpeechBoundary(listOf(twoX), 50L)
        assertEquals(listOf(twoX), unchanged)
    }

    @Test
    fun `剪完口播后字幕时间轴同步前移且保留已删快照配合UndoStack一键还原`() {
        val src = ClipSource.session("room/20261202")
        val segments = listOf(ClipSegment.Video(id = "v1", source = src, range = ClipRange(0L, 10_000L)))
        val cues = listOf(
            SubtitleCue(0L, 1_500L, "开场白"),
            SubtitleCue(1_500L, 2_500L, "呃，那个"),
            SubtitleCue(4_500L, 7_000L, "正文内容", "Main content"),
            SubtitleCue(7_200L, 9_000L, "结尾总结"),
        )
        val options = SpeechCutOptions(minPauseMillis = 600L, keepPausePaddingMillis = 120L)
        val doc = buildSpeechCutDocument(cues, totalDurationMillis = 10_000L, options = options)

        val undoStack = UndoStack<SpeechCutSnapshot>()
        undoStack.push(SpeechCutSnapshot(segments, cues, doc))

        val cuts = mergeCutRanges(collectFillerCutRanges(doc) + collectSilenceCutRanges(doc, options))
        // 水词 [1500, 2500] + 句间静音 [2560, 4440] + 片尾静音 [9120, 10000]
        // 注意 [2500, 2560] 仅 60ms (< MIN_VIDEO_MILLIS)，会被 applySpeechCut 自动吸收！
        val applied = applySpeechCut(segments, cues, doc, cuts, options)

        // 验证正文与结尾准确前移对齐，且无水词残留
        assertEquals(3, applied.cues.size)
        assertEquals("开场白", applied.cues[0].source)
        assertEquals(0L, applied.cues[0].startMillis)
        assertEquals(1_500L, applied.cues[0].endMillis)

        assertEquals("正文内容", applied.cues[1].source)
        assertEquals("Main content", applied.cues[1].translation)
        assertEquals(1_560L, applied.cues[1].startMillis) // 4500 - 1000(filler) - 60(absorbed sliver) - 1880(pause) = 1560
        assertEquals(4_060L, applied.cues[1].endMillis)

        assertEquals("结尾总结", applied.cues[2].source)
        assertEquals(4_260L, applied.cues[2].startMillis)
        assertEquals(6_060L, applied.cues[2].endMillis)

        // 验证时间线总长与已删快照一致，且支持 UI 切换显示/隐藏已删片段
        assertEquals(totalDurationMs(applied.segments), applied.document.totalDurationMillis)
        assertTrue(applied.document.deletedEntries.isNotEmpty())
        assertTrue(applied.document.visibleEntries(showDeleted = true).size > applied.document.visibleEntries(showDeleted = false).size)
        assertTrue(applied.document.visibleEntries(showDeleted = false).none { it.deleted })

        // 验证纯函数 reprojectCuesAfterCuts 独立调用（部分重叠截断 + 整体前移）
        val directReproj = reprojectCuesAfterCuts(
            cues = listOf(
                SubtitleCue(0L, 3_000L, "横跨前半"),
                SubtitleCue(2_000L, 4_000L, "全被切掉"),
                SubtitleCue(5_000L, 6_000L, "后段前移"),
            ),
            cutRanges = listOf(ClipRange(2_000L, 4_000L)),
        )
        assertEquals(
            listOf(
                SubtitleCue(0L, 2_000L, "横跨前半"),
                SubtitleCue(3_000L, 4_000L, "后段前移"),
            ),
            directReproj,
        )

        // UndoStack 一键还原
        val restored = undoStack.undo(SpeechCutSnapshot(applied.segments, applied.cues, applied.document))
        assertNotNull(restored)
        assertEquals(segments, restored!!.segments)
        assertEquals(cues, restored.cues)
        assertEquals(doc, restored.document)
    }

    // ───────────────────── 5. EditorSubtitleRunner: 项目级 JSONL 原子持久化与损坏容错 ─────────────────────

    @Test
    fun `项目级editor_subtitles原子持久化与损坏行容错`() {
        val projectDir = tempFolder.newFolder("proj-persist")
        val original = listOf(
            SubtitleCue(5_000L, 7_500L, "第二行\n多行正文", "Line 2\nMultiline"),
            SubtitleCue(1_000L, 3_000L, "第一句", "First"),
            SubtitleCue(4_000L, 4_000L, "零长应忽略"),
            SubtitleCue(-100L, 500L, "负数应忽略"),
            SubtitleCue(8_000L, 9_000L, "   ", ""),
        )

        saveProjectSubtitles(projectDir, original)

        val file = projectSubtitlesFile(projectDir)
        assertTrue(file.isFile)
        assertTrue("不得残留 .tmp 临时文件", projectDir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })

        val loaded = loadProjectSubtitles(projectDir)
        assertEquals(
            listOf(
                SubtitleCue(1_000L, 3_000L, "第一句", "First"),
                SubtitleCue(5_000L, 7_500L, "第二行\n多行正文", "Line 2\nMultiline"),
            ),
            loaded,
        )
        // 与 SubtitleCues.readSubtitleJsonl 100% 互通
        assertEquals(loaded, readSubtitleJsonl(file))

        // 写入 BOM、空行、截断损坏 JSON、非法字段类型与正常行混合
        file.writeText(
            "\uFEFF" +
                """{"s":1000,"e":2000,"x":"合法1","y":"ok1"}""" + "\n" +
                "\n" +
                "{corrupted truncated json\n" +
                """{"s":"bad","e":3000,"x":"非法类型"}""" + "\n" +
                """{"s":5000,"e":4000,"x":"倒置时间"}""" + "\n" +
                """{"s":3000,"e":4500,"x":"合法2","y":""}""" + "\n",
            Charsets.UTF_8,
        )
        val recovered = loadProjectSubtitles(projectDir)
        assertEquals(
            listOf(
                SubtitleCue(1_000L, 2_000L, "合法1", "ok1"),
                SubtitleCue(3_000L, 4_500L, "合法2", ""),
            ),
            recovered,
        )

        assertTrue(clearProjectSubtitles(projectDir))
        assertFalse(file.exists())
        assertTrue("重复清理应幂等返回 true", clearProjectSubtitles(projectDir))
        assertTrue(loadProjectSubtitles(projectDir).isEmpty())
    }

    // ───────────────────── 6. EditorSubtitleRunner: 局部范围合并与全链路识别 ─────────────────────

    @Test
    fun `mergeScopedSubtitles仅替换目标区间并完整保留区间外已有字幕`() {
        val existing = listOf(
            SubtitleCue(0L, 2_000L, "区间前完整保留"),
            SubtitleCue(3_500L, 4_500L, "跨左边界"),
            SubtitleCue(5_000L, 7_000L, "区间内旧字幕"),
            SubtitleCue(8_500L, 9_500L, "跨右边界"),
            SubtitleCue(10_000L, 12_000L, "区间后完整保留"),
        )
        val incoming = listOf(
            SubtitleCue(3_900L, 6_000L, "新字幕1"), // 起点超出左边界，应夹紧到 4000
            SubtitleCue(6_500L, 9_200L, "新字幕2"), // 终点超出右边界，应夹紧到 9000
        )

        val merged = mergeScopedSubtitles(existing, incoming, ClipRange(4_000L, 9_000L))
        assertEquals(
            listOf(
                SubtitleCue(0L, 2_000L, "区间前完整保留"),
                SubtitleCue(3_500L, 4_000L, "跨左边界"),
                SubtitleCue(4_000L, 6_000L, "新字幕1"),
                SubtitleCue(6_500L, 9_000L, "新字幕2"),
                SubtitleCue(9_000L, 9_500L, "跨右边界"),
                SubtitleCue(10_000L, 12_000L, "区间后完整保留"),
            ),
            merged,
        )
    }

    @Test
    fun `全量识别自动复用录播场次subtitles_jsonl并对倍速外部片段投影回时间轴`() = runBlocking {
        val recordingsRoot = tempFolder.newFolder("recordings")
        val projectDir = tempFolder.newFolder("project-all")

        // 准备录播场次 session.mp4 + 已有 subtitles.jsonl
        val sessionRel = "bilibili_100/20261202_100000"
        val sessionDir = File(recordingsRoot, sessionRel).apply { mkdirs() }
        val sessionMp4 = File(sessionDir, "session.mp4").apply { writeBytes(ByteArray(128)) }
        SubtitleStore.replace(
            sessionDir,
            listOf(
                SubtitleCue(2_000L, 5_000L, "场次复用句1", "Session 1"),
                SubtitleCue(6_000L, 9_000L, "场次复用句2"),
            ),
        )

        // 准备外部导入视频文件（2x 倍速）
        val mediaDir = File(projectDir, "media").apply { mkdirs() }
        val externalMp4 = File(mediaDir, "ext.mp4").apply { writeBytes(ByteArray(128)) }

        val segSession = ClipSegment.Video(
            id = "seg-session",
            source = ClipSource.session(sessionRel),
            range = ClipRange(1_000L, 11_000L), // 输出 [0, 10000)
            speed = 1f,
        )
        val segFast = ClipSegment.Video(
            id = "seg-fast",
            source = ClipSource.file("media/ext.mp4"),
            range = ClipRange(0L, 12_000L), // 2x 倍速 -> 输出 [10000, 16000)
            speed = 2f,
        )
        val project = ClipProject(name = "测试工程", segments = listOf(segSession, segFast))

        val materialOf: (ClipSource) -> ClipMaterial? = { src ->
            when (src.kind) {
                ClipSourceKind.SESSION -> ClipMaterial(listOf(MaterialPart(sessionMp4, 0L, 20_000L)))
                ClipSourceKind.FILE -> ClipMaterial(listOf(MaterialPart(externalMp4, 0L, 20_000L)))
            }
        }

        val asrCalls = AtomicInteger(0)
        val progressEvents = mutableListOf<EditorSubtitleProgress>()

        // 1) forceReRecognize = false：场次段复用，仅外部段调 ASR
        val first = recognizeTimelineSubtitles(
            project = project,
            projectDir = projectDir,
            recordingsRoot = recordingsRoot,
            config = MonitorConfig(),
            scope = EditorSubtitleScope.All,
            forceReRecognize = false,
            materialOf = materialOf,
            onProgress = { progressEvents += it },
            extractSliceAudio = { _, wav, _ ->
                wav.writeBytes(ByteArray(64))
                FFmpegEngine.AudioExtractStatus.OK
            },
            transcribeAudio = { _, _ ->
                asrCalls.incrementAndGet()
                // 原速 12s WAV 内 [2000, 6000] -> 2x 倍速投影为偏移 [1000, 3000] -> 时间线 [11000, 13000]
                listOf(SubtitleCue(2_000L, 6_000L, "倍速新识别"))
            },
        )

        assertEquals(1, asrCalls.get())
        assertEquals(2, first.reusedSessionCount)
        assertEquals(1, first.newlyRecognizedCount)
        assertEquals(
            listOf(
                SubtitleCue(1_000L, 4_000L, "场次复用句1", "Session 1"),
                SubtitleCue(5_000L, 8_000L, "场次复用句2"),
                SubtitleCue(11_000L, 13_000L, "倍速新识别"),
            ),
            first.cues,
        )
        assertEquals(first.cues, loadProjectSubtitles(projectDir))
        assertEquals(1f, progressEvents.last().fraction, 0.0001f)

        // 2) forceReRecognize = true：场次段强制重新识别
        asrCalls.set(0)
        val forced = recognizeTimelineSubtitles(
            project = project,
            projectDir = projectDir,
            recordingsRoot = recordingsRoot,
            config = MonitorConfig(),
            scope = EditorSubtitleScope.All,
            forceReRecognize = true,
            materialOf = materialOf,
            extractSliceAudio = { _, wav, _ ->
                wav.writeBytes(ByteArray(64))
                FFmpegEngine.AudioExtractStatus.OK
            },
            transcribeAudio = { _, _ ->
                val callNo = asrCalls.incrementAndGet()
                listOf(SubtitleCue(0L, 2_000L, "强刷识别#$callNo"))
            },
        )
        assertEquals(2, asrCalls.get())
        assertEquals(0, forced.reusedSessionCount)
        assertEquals(2, forced.newlyRecognizedCount)
        assertEquals(
            listOf(
                SubtitleCue(0L, 2_000L, "强刷识别#1"),
                SubtitleCue(10_000L, 11_000L, "强刷识别#2"),
            ),
            forced.cues,
        )
    }

    @Test
    fun `局部Segment与Range识别仅替换目标区间并完整保留其余区间字幕`() = runBlocking {
        val recordingsRoot = tempFolder.newFolder("recordings-scoped")
        val projectDir = tempFolder.newFolder("project-scoped")
        val mediaDir = File(projectDir, "media").apply { mkdirs() }
        val fileA = File(mediaDir, "a.mp4").apply { writeBytes(ByteArray(64)) }
        val fileB = File(mediaDir, "b.mp4").apply { writeBytes(ByteArray(64)) }
        val fileC = File(mediaDir, "c.mp4").apply { writeBytes(ByteArray(64)) }

        val segA = ClipSegment.Video(id = "segA", source = ClipSource.file("media/a.mp4"), range = ClipRange(0L, 10_000L))
        val segB = ClipSegment.Video(id = "segB", source = ClipSource.file("media/b.mp4"), range = ClipRange(0L, 10_000L))
        val segC = ClipSegment.Video(id = "segC", source = ClipSource.file("media/c.mp4"), range = ClipRange(0L, 10_000L))
        val project = ClipProject(name = "局部测试", segments = listOf(segA, segB, segC))

        val materialOf: (ClipSource) -> ClipMaterial? = { src ->
            when (src.ref) {
                "media/a.mp4" -> ClipMaterial(listOf(MaterialPart(fileA, 0L, 10_000L)))
                "media/b.mp4" -> ClipMaterial(listOf(MaterialPart(fileB, 0L, 10_000L)))
                "media/c.mp4" -> ClipMaterial(listOf(MaterialPart(fileC, 0L, 10_000L)))
                else -> null
            }
        }

        // 先落盘三段已有字幕
        saveProjectSubtitles(
            projectDir,
            listOf(
                SubtitleCue(1_000L, 3_000L, "A段旧字幕"),
                SubtitleCue(12_000L, 14_000L, "B段旧字幕"),
                SubtitleCue(22_000L, 25_000L, "C段旧字幕"),
            ),
        )

        // 1) 仅识别 segB
        val extractedSlices = mutableListOf<ExportSlice>()
        val segResult = recognizeTimelineSubtitles(
            project = project,
            projectDir = projectDir,
            recordingsRoot = recordingsRoot,
            config = MonitorConfig(),
            scope = EditorSubtitleScope.Segment("segB"),
            materialOf = materialOf,
            extractSliceAudio = { slice, wav, _ ->
                extractedSlices += slice
                wav.writeBytes(ByteArray(64))
                FFmpegEngine.AudioExtractStatus.OK
            },
            transcribeAudio = { _, _ ->
                listOf(SubtitleCue(1_000L, 4_000L, "B段新字幕"))
            },
        )

        assertEquals(1, extractedSlices.size)
        assertEquals(fileB, extractedSlices[0].file)
        assertEquals(10_000L, extractedSlices[0].atMillis)
        assertEquals(
            listOf(
                SubtitleCue(1_000L, 3_000L, "A段旧字幕"),
                SubtitleCue(11_000L, 14_000L, "B段新字幕"),
                SubtitleCue(22_000L, 25_000L, "C段旧字幕"),
            ),
            segResult.cues,
        )
        assertEquals(segResult.cues, loadProjectSubtitles(projectDir))

        // 2) 仅识别 Range [5000, 15000)，横跨 A 后半与 B 前半，应保留 A 前半 [1000, 3000] 与 C [22000, 25000]
        extractedSlices.clear()
        val rangeResult = recognizeTimelineSubtitles(
            project = project,
            projectDir = projectDir,
            recordingsRoot = recordingsRoot,
            config = MonitorConfig(),
            scope = EditorSubtitleScope.Range(5_000L, 15_000L),
            materialOf = materialOf,
            extractSliceAudio = { slice, wav, _ ->
                extractedSlices += slice
                wav.writeBytes(ByteArray(64))
                FFmpegEngine.AudioExtractStatus.OK
            },
            transcribeAudio = { wav, _ ->
                val tag = if (wav.name.contains("0")) "A后半新" else "B前半新"
                listOf(SubtitleCue(500L, 2_000L, tag))
            },
        )

        assertEquals(2, extractedSlices.size)
        assertEquals(5_000L, extractedSlices[0].inMillis)
        assertEquals(10_000L, extractedSlices[0].outMillis)
        assertEquals(5_000L, extractedSlices[0].atMillis)
        assertEquals(0L, extractedSlices[1].inMillis)
        assertEquals(5_000L, extractedSlices[1].outMillis)
        assertEquals(10_000L, extractedSlices[1].atMillis)
        assertEquals(
            listOf(
                SubtitleCue(1_000L, 3_000L, "A段旧字幕"),
                SubtitleCue(5_500L, 7_000L, "A后半新"),
                SubtitleCue(10_500L, 12_000L, "B前半新"),
                SubtitleCue(22_000L, 25_000L, "C段旧字幕"),
            ),
            rangeResult.cues,
        )
    }

    @Test
    fun `局部识别以传入基底合并成功切片且失败与区间外字幕保留并不落盘`() = runBlocking {
        val recordingsRoot = tempFolder.newFolder("recordings-scoped-no-persist")
        val projectDir = tempFolder.newFolder("project-scoped-no-persist")
        val mediaDir = File(projectDir, "media").apply { mkdirs() }
        val fileA = File(mediaDir, "a.mp4").apply { writeBytes(ByteArray(64)) }
        val fileB = File(mediaDir, "b.mp4").apply { writeBytes(ByteArray(64)) }
        val fileC = File(mediaDir, "c.mp4").apply { writeBytes(ByteArray(64)) }
        val project = ClipProject(
            name = "局部不落盘测试",
            segments = listOf(
                ClipSegment.Video("segA", ClipSource.file("media/a.mp4"), ClipRange(0L, 10_000L)),
                ClipSegment.Video("segB", ClipSource.file("media/b.mp4"), ClipRange(0L, 10_000L)),
                ClipSegment.Video("segC", ClipSource.file("media/c.mp4"), ClipRange(0L, 10_000L)),
            ),
        )
        val materialOf: (ClipSource) -> ClipMaterial? = { source ->
            val file = when (source.ref) {
                "media/a.mp4" -> fileA
                "media/b.mp4" -> fileB
                "media/c.mp4" -> fileC
                else -> null
            }
            file?.let { ClipMaterial(listOf(MaterialPart(it, 0L, 10_000L))) }
        }
        val baseCues = listOf(
            SubtitleCue(1_000L, 3_000L, "A段区间前"),
            SubtitleCue(6_000L, 8_000L, "A段旧字幕"),
            SubtitleCue(12_000L, 14_000L, "失败B段保留"),
            SubtitleCue(22_000L, 25_000L, "C段旧字幕"),
            SubtitleCue(26_000L, 28_000L, "C段区间外保留"),
        )
        val diskSentinel = listOf(SubtitleCue(40_000L, 41_000L, "磁盘内容不应变化"))
        saveProjectSubtitles(projectDir, diskSentinel)
        val asrCalls = AtomicInteger(0)

        val result = recognizeTimelineSubtitles(
            project = project,
            projectDir = projectDir,
            recordingsRoot = recordingsRoot,
            config = MonitorConfig(),
            scope = EditorSubtitleScope.Range(5_000L, 25_000L),
            materialOf = materialOf,
            persistToDisk = false,
            baseCues = baseCues,
            extractSliceAudio = { slice, wav, _ ->
                if (slice.file.name == "b.mp4") {
                    FFmpegEngine.AudioExtractStatus.FAILED
                } else {
                    wav.writeBytes(ByteArray(64))
                    FFmpegEngine.AudioExtractStatus.OK
                }
            },
            transcribeAudio = { _, _ ->
                when (asrCalls.getAndIncrement()) {
                    0 -> listOf(SubtitleCue(500L, 2_000L, "A段新字幕"))
                    else -> listOf(SubtitleCue(1_000L, 3_000L, "C段新字幕"))
                }
            },
        )

        assertEquals(2, asrCalls.get())
        assertEquals(
            listOf(
                SubtitleCue(1_000L, 3_000L, "A段区间前"),
                SubtitleCue(5_500L, 7_000L, "A段新字幕"),
                SubtitleCue(12_000L, 14_000L, "失败B段保留"),
                SubtitleCue(21_000L, 23_000L, "C段新字幕"),
                SubtitleCue(26_000L, 28_000L, "C段区间外保留"),
            ),
            result.cues,
        )
        assertEquals(listOf(ClipRange(5_000L, 10_000L), ClipRange(20_000L, 25_000L)), result.replacedRanges)
        assertFalse(result.allSlicesSucceeded)
        assertEquals(diskSentinel, loadProjectSubtitles(projectDir))
    }

    // ───────────────────── 7. EditorSubtitleRunner: 缺模型配置校验与无音轨处理 ─────────────────────

    @Test
    fun `缺模型或模块关闭时返回清晰中文报错且无音轨段跳过不崩溃`() = runBlocking {
        val recordingsRoot = tempFolder.newFolder("recordings-cfg")
        val projectDir = tempFolder.newFolder("project-cfg")
        val mediaDir = File(projectDir, "media").apply { mkdirs() }
        val videoFile = File(mediaDir, "clip.mp4").apply { writeBytes(ByteArray(64)) }

        val project = ClipProject(
            name = "校验测试",
            segments = listOf(ClipSegment.Video(id = "v1", source = ClipSource.file("media/clip.mp4"), range = ClipRange(0L, 4_000L))),
        )
        val materialOf: (ClipSource) -> ClipMaterial? = {
            ClipMaterial(listOf(MaterialPart(videoFile, 0L, 4_000L)))
        }

        // 模块关闭
        try {
            recognizeTimelineSubtitles(
                project = project,
                projectDir = projectDir,
                recordingsRoot = recordingsRoot,
                config = MonitorConfig(subtitleModuleEnabled = false),
                materialOf = materialOf,
                transcribeAudio = { _, _ -> emptyList() },
            )
            fail("模块关闭时应抛出清晰错误")
        } catch (e: IllegalStateException) {
            assertTrue(e.message.orEmpty().contains("内置字幕模块已卸载关闭"))
        }

        // 真实引擎路径下未导入离线引擎/模型时，复用 BuiltInSubtitleRuntime 给出明确提示
        try {
            recognizeTimelineSubtitles(
                project = project,
                projectDir = projectDir,
                recordingsRoot = recordingsRoot,
                config = MonitorConfig(subtitleModuleEnabled = true, subtitleEngineMode = "local"),
                materialOf = materialOf,
                transcribeAudio = null,
            )
            fail("缺少引擎/模型时应抛出清晰错误")
        } catch (e: IllegalStateException) {
            val msg = e.message.orEmpty()
            assertTrue("错误文案应提示缺失引擎、模型或 FFmpeg：$msg", msg.contains("引擎") || msg.contains("模型") || msg.contains("FFmpeg"))
        }

        // 无音轨段优雅跳过并附警告
        val noAudioRes = recognizeTimelineSubtitles(
            project = project,
            projectDir = projectDir,
            recordingsRoot = recordingsRoot,
            config = MonitorConfig(),
            materialOf = materialOf,
            extractSliceAudio = { _, _, _ -> FFmpegEngine.AudioExtractStatus.NO_AUDIO },
            transcribeAudio = { _, _ -> fail("无音轨切片不应进入识别"); emptyList() },
        )
        assertTrue(noAudioRes.cues.isEmpty())
        assertTrue(noAudioRes.warnings.any { it.contains("无音轨") })
    }

    // ───────────────────── 8. EditorSubtitleRunner: 协程取消立刻终止并清理临时音频 ─────────────────────

    @Test
    fun `协程取消立即中止识别彻底清理临时WAV且不破坏原有持久化字幕`() = runBlocking {
        val recordingsRoot = tempFolder.newFolder("recordings-cancel")
        val projectDir = tempFolder.newFolder("project-cancel")
        val mediaDir = File(projectDir, "media").apply { mkdirs() }
        val videoFile = File(mediaDir, "clip.mp4").apply { writeBytes(ByteArray(64)) }

        val existing = listOf(SubtitleCue(0L, 2_000L, "原有字幕不得被覆盖"))
        saveProjectSubtitles(projectDir, existing)

        val project = ClipProject(
            name = "取消测试",
            segments = listOf(ClipSegment.Video(id = "v1", source = ClipSource.file("media/clip.mp4"), range = ClipRange(0L, 5_000L))),
        )
        val materialOf: (ClipSource) -> ClipMaterial? = {
            ClipMaterial(listOf(MaterialPart(videoFile, 0L, 5_000L)))
        }

        val enteredAsr = CompletableDeferred<File>()
        var cancelledInRunner = false

        val job = launch(Dispatchers.Default) {
            try {
                recognizeTimelineSubtitles(
                    project = project,
                    projectDir = projectDir,
                    recordingsRoot = recordingsRoot,
                    config = MonitorConfig(),
                    materialOf = materialOf,
                    extractSliceAudio = { _, wav, _ ->
                        wav.writeBytes(ByteArray(128))
                        FFmpegEngine.AudioExtractStatus.OK
                    },
                    transcribeAudio = { wav, _ ->
                        enteredAsr.complete(wav)
                        delay(30_000L)
                        listOf(SubtitleCue(0L, 1_000L, "不应写入"))
                    },
                )
            } catch (e: CancellationException) {
                cancelledInRunner = true
                throw e
            }
        }

        val createdWav = enteredAsr.await()
        assertTrue("进入识别时临时 WAV 应存在", createdWav.isFile)

        job.cancelAndJoin()

        assertTrue("应正确向上传递 CancellationException", cancelledInRunner)
        assertFalse("取消后临时 WAV 必须立即删除", createdWav.exists())
        val cacheDir = BuiltInSubtitleRuntime.cacheDir(BuiltInSubtitleRuntime.root(recordingsRoot))
        val leftover = cacheDir.listFiles().orEmpty().filter { it.name.startsWith("editor-sub-") }
        assertTrue("取消后不得残留 editor-sub 临时目录：$leftover", leftover.isEmpty())
        assertEquals("取消不得破坏已有 editor_subtitles.jsonl", existing, loadProjectSubtitles(projectDir))
    }

    // ───────────────────── 9. 真实 FFmpeg 端到端切片 WAV 提取验证（有本机 FFmpeg 时运行） ─────────────────────

    @Test
    fun `真实FFmpeg提取二倍速切片原速WAV并投影字幕后清理临时文件`() = runBlocking {
        val ffmpeg = FFmpegEngine.resolveFfmpegPath()
        assumeTrue("需要本地 FFmpeg 执行端到端 WAV 提取验证", File(ffmpeg).isFile)

        val recordingsRoot = tempFolder.newFolder("recordings-ffmpeg")
        val projectDir = tempFolder.newFolder("project-ffmpeg")
        val mediaDir = File(projectDir, "media").apply { mkdirs() }
        val inputMp4 = File(mediaDir, "tone.mp4")

        val genProc = ProcessBuilder(
            ffmpeg, "-nostdin", "-y", "-v", "error",
            "-f", "lavfi", "-i", "color=c=black:s=320x240:r=25",
            "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000",
            "-t", "4",
            "-c:v", "libx264", "-c:a", "aac", "-pix_fmt", "yuv420p",
            inputMp4.absolutePath,
        ).redirectErrorStream(true).start()
        assertTrue(genProc.waitFor(40, TimeUnit.SECONDS))
        assertEquals(0, genProc.exitValue())

        val seg = ClipSegment.Video(
            id = "real-fast",
            source = ClipSource.file("media/tone.mp4"),
            range = ClipRange(1_000L, 3_000L), // 源区间 2000ms，2x 输出 1000ms
            speed = 2f,
        )
        val project = ClipProject(name = "真FFmpeg提取", segments = listOf(seg))
        var inspectedWavDurationMs = 0L
        var capturedWavFile: File? = null

        val result = recognizeTimelineSubtitles(
            project = project,
            projectDir = projectDir,
            recordingsRoot = recordingsRoot,
            config = MonitorConfig(ffmpegPath = ffmpeg),
            scope = EditorSubtitleScope.All,
            transcribeAudio = { wav, _ ->
                capturedWavFile = wav
                val wavRange = AudioVadSegmenter.inspectPcm16Mono16kWav(wav)
                assertNotNull("提取产物必须是标准 16kHz 单声道 PCM16 WAV", wavRange)
                inspectedWavDurationMs = wavRange!!.durationMillis
                listOf(SubtitleCue(400L, 1_600L, "实测音频识别"))
            },
        )

        // 原速 WAV 长度应约 2000ms（而非被误截断成 2x 后的 1000ms）
        assertTrue("原速 WAV 应约 2000ms，实际=${inspectedWavDurationMs}ms", inspectedWavDurationMs in 1_850L..2_150L)
        assertEquals(listOf(SubtitleCue(200L, 800L, "实测音频识别")), result.cues)
        assertNotNull(capturedWavFile)
        assertFalse("识别完成后临时 WAV 必须清理", capturedWavFile!!.exists())
    }

    @Test
    fun `倒放片段剪口播按播放顺序翻转切除源素材端并保持剩余段正确顺序`() {
        val seg = ClipSegment.Video(
            id = "rev-1",
            source = ClipSource.file("media/a.mp4"),
            range = ClipRange(0L, 10_000L),
            reversed = true,
            speed = 1f,
        )
        // 删除时间轴 [2s, 4s]（倒放对应源素材 [6s, 8s]）
        val cutResult = applySpeechCut(
            segments = listOf(seg),
            cues = emptyList(),
            document = buildSpeechCutDocument(emptyList(), totalDurationMillis = 10_000L),
            cutRanges = listOf(ClipRange(2_000L, 4_000L)),
        )
        assertEquals(2, cutResult.segments.size)
        val first = cutResult.segments[0] as ClipSegment.Video
        val second = cutResult.segments[1] as ClipSegment.Video
        assertTrue(first.reversed && second.reversed)
        assertEquals(ClipRange(8_000L, 10_000L), first.range)
        assertEquals(ClipRange(0L, 6_000L), second.range)
    }

    @Test
    fun `倒放切片裁剪与识别字幕投影均正确翻转时间戳`() {
        val slice = ExportSlice(
            file = File("a.mp4"),
            inMillis = 0L,
            outMillis = 10_000L,
            atMillis = 5_000L,
            speed = 2f, // 输出时长 5_000ms
            reversed = true,
        )
        // 截取时间轴 [6_000, 8_000] -> 局部 [1_000, 3_000] -> 源距末尾 [2_000, 6_000] -> 源区间 [4_000, 8_000]
        val clipped = checkNotNull(clipSliceToTimelineRange(slice, 6_000L, 8_000L))
        assertEquals(4_000L, clipped.inMillis)
        assertEquals(8_000L, clipped.outMillis)
        assertEquals(6_000L, clipped.atMillis)

        // 原声 [1_000, 3_000] 在 10_000ms 源长倒放后位于距起点 [7_000, 9_000]，2x 变速后位于 [3_500, 4_500] + atMillis(5_000)
        val cues = projectSliceRecognizedCues(
            localCues = listOf(SubtitleCue(1_000L, 3_000L, "倒放字幕")),
            slice = slice,
        )
        assertEquals(listOf(SubtitleCue(8_500L, 9_500L, "倒放字幕")), cues)
    }

    @Test
    fun `剪口播内部裁切仅在原首尾保留淡入淡出不在切缝处重复淡入淡出`() {
        val seg = ClipSegment.Video(
            id = "fade-cut",
            source = ClipSource.file("media/a.mp4"),
            range = ClipRange(0L, 10_000L),
            fadeInMillis = 1_000L,
            fadeOutMillis = 2_000L,
            audioFadeInMillis = 500L,
            audioFadeOutMillis = 1_500L,
        )
        val cutResult = applySpeechCut(
            segments = listOf(seg),
            cues = emptyList(),
            document = buildSpeechCutDocument(emptyList(), totalDurationMillis = 10_000L),
            cutRanges = listOf(ClipRange(3_000L, 5_000L)),
        )
        assertEquals(2, cutResult.segments.size)
        val first = cutResult.segments[0] as ClipSegment.Video
        val second = cutResult.segments[1] as ClipSegment.Video
        assertEquals(1_000L, first.fadeInMillis)
        assertEquals(0L, first.fadeOutMillis)
        assertEquals(500L, first.audioFadeInMillis)
        assertEquals(0L, first.audioFadeOutMillis)
        assertEquals(0L, second.fadeInMillis)
        assertEquals(2_000L, second.fadeOutMillis)
        assertEquals(0L, second.audioFadeInMillis)
        assertEquals(1_500L, second.audioFadeOutMillis)
    }
}
