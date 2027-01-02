package com.liverec.desktop.editing

import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.postprocess.GpuEncoder
import com.liverec.desktop.translate.SubtitleCue
import com.liverec.desktop.translate.mapSliceSubtitles
import com.liverec.desktop.ui.editing.canContinueSeamlessSlice
import com.liverec.desktop.ui.editing.computeScrubLocalMillis
import com.liverec.desktop.ui.editing.nextShuttleSpeed
import com.liverec.desktop.ui.screens.editorExportSegmentsForRange
import com.liverec.desktop.ui.screens.remapSubtitlesForEnabledSegments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class QuickEditFeaturesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun source(ref: String = "room/20260101_000000") = ClipSource.session(ref)

    private fun video(
        inMs: Long,
        outMs: Long,
        reversed: Boolean = false,
        disabled: Boolean = false,
        muted: Boolean = false,
        speed: Float = ClipProject.DEFAULT_SPEED,
        id: String = "v-$inMs-$outMs",
    ) = ClipSegment.Video(
        id = id,
        source = source(),
        range = ClipRange(inMs, outMs),
        muted = muted,
        speed = speed,
        reversed = reversed,
        disabled = disabled,
    )

    private fun still(durationMs: Long, disabled: Boolean = false, id: String = "s-$durationMs") =
        ClipSegment.Still(
            id = id,
            source = ClipSource.file("media/freeze.png"),
            durationMillis = durationMs,
            disabled = disabled,
        )

    @Test
    fun `旧工程 JSON 兼容与倒放禁用字段往返保留`() {
        val legacyJson = """
            {
              "version": 1,
              "name": "legacy",
              "segments": [
                {"id":"v1","type":"video","source":{"kind":"SESSION","ref":"s"},"inMillis":0,"outMillis":5000},
                {"id":"s1","type":"still","source":{"kind":"FILE","ref":"a.png"},"durationMillis":2000}
              ]
            }
        """.trimIndent()
        val legacyDecoded = decodeClipProject(legacyJson)
        assertNotNull(legacyDecoded)
        val legacyVideo = legacyDecoded!!.segments[0] as ClipSegment.Video
        val legacyStill = legacyDecoded.segments[1] as ClipSegment.Still
        assertFalse(legacyVideo.reversed)
        assertFalse(legacyVideo.disabled)
        assertFalse(legacyStill.disabled)

        val project = ClipProject(
            name = "quick-edit",
            segments = listOf(
                video(1_000, 9_000, reversed = true, disabled = true, muted = true, speed = 1.5f),
                still(3_000, disabled = true),
            ),
        )
        val roundtrip = decodeClipProject(encodeClipProject(project))!!
        val rtVideo = roundtrip.segments[0] as ClipSegment.Video
        val rtStill = roundtrip.segments[1] as ClipSegment.Still
        assertTrue(rtVideo.reversed)
        assertTrue(rtVideo.disabled)
        assertTrue(rtVideo.muted)
        assertEquals(1.5f, rtVideo.speed, 0.001f)
        assertTrue(rtStill.disabled)
    }

    @Test
    fun `倒放视频按播放时间分割会镜像映射区间并保留属性`() {
        val seg = video(1_000, 9_000, reversed = true, disabled = false, muted = true, speed = 1f)
        val pair = splitSegment(seg, splitOffsetMs = 2_000)
        assertNotNull(pair)
        val (first, second) = pair!!
        first as ClipSegment.Video
        second as ClipSegment.Video
        assertEquals(7_000L, first.inMillis)
        assertEquals(9_000L, first.outMillis)
        assertEquals(1_000L, second.inMillis)
        assertEquals(7_000L, second.outMillis)
        assertTrue(first.reversed && second.reversed)
        assertTrue(first.muted && second.muted)

        val fastRev = video(1_000, 9_000, reversed = true, speed = 2f)
        val fastPair = splitSegment(fastRev, splitOffsetMs = 1_000)!!
        val (f1, f2) = fastPair
        assertEquals(7_000L, (f1 as ClipSegment.Video).inMillis)
        assertEquals(9_000L, f1.outMillis)
        assertEquals(1_000L, (f2 as ClipSegment.Video).inMillis)
        assertEquals(7_000L, f2.outMillis)
        assertEquals(2f, f1.speed, 0.001f)
    }

    @Test
    fun `Q 和 W 裁剪到播放头正确处理正放 倒放与图片`() {
        // 正放视频：先来一段 5s 前置，再来一段 8s 目标
        val segments = listOf(video(0, 5_000, id = "v1"), video(0, 8_000, id = "v2"))
        val leftTrimmed = trimSegmentToPlayhead(segments, playheadMillis = 7_500, edge = TrimEdge.LEFT)
        assertNotNull(leftTrimmed)
        val v2Left = leftTrimmed!!.first[1] as ClipSegment.Video
        assertEquals(2_500L, v2Left.inMillis)
        assertEquals(8_000L, v2Left.outMillis)
        assertEquals(5_000L, leftTrimmed.second)

        val rightTrimmed = trimSegmentToPlayhead(segments, playheadMillis = 10_500, edge = TrimEdge.RIGHT)
        assertNotNull(rightTrimmed)
        val v2Right = rightTrimmed!!.first[1] as ClipSegment.Video
        assertEquals(0L, v2Right.inMillis)
        assertEquals(5_500L, v2Right.outMillis)
        assertEquals(10_500L, rightTrimmed.second)

        // 倒放视频 [1000, 9000]：裁左边丢弃最前播放的 2s（对应素材顶部 7000..9000）
        val revList = listOf(video(1_000, 9_000, reversed = true, id = "rev"))
        val revLeft = trimSegmentToPlayhead(revList, playheadMillis = 2_000, edge = TrimEdge.LEFT)!!
        val revLeftSeg = revLeft.first[0] as ClipSegment.Video
        assertEquals(1_000L, revLeftSeg.inMillis)
        assertEquals(7_000L, revLeftSeg.outMillis)
        assertEquals(0L, revLeft.second)

        // 倒放视频裁右边：播放头在 6000，丢弃最后播放的 2s（对应素材底部 1000..3000）
        val revRight = trimSegmentToPlayhead(revList, playheadMillis = 6_000, edge = TrimEdge.RIGHT)!!
        val revRightSeg = revRight.first[0] as ClipSegment.Video
        assertEquals(3_000L, revRightSeg.inMillis)
        assertEquals(9_000L, revRightSeg.outMillis)
        assertEquals(6_000L, revRight.second)

        // 图片定格 Q/W 裁剪
        val stillList = listOf(still(5_000))
        val stillLeft = trimSegmentToPlayhead(stillList, playheadMillis = 2_000, edge = TrimEdge.LEFT)!!
        assertEquals(3_000L, stillLeft.first[0].durationMillis)
        val stillRight = trimSegmentToPlayhead(stillList, playheadMillis = 2_000, edge = TrimEdge.RIGHT)!!
        assertEquals(2_000L, stillRight.first[0].durationMillis)

        // 贴边无效操作返回 null
        assertNull(trimSegmentToPlayhead(stillList, playheadMillis = 0L, edge = TrimEdge.LEFT))
    }

    @Test
    fun `上一段下一段剪辑点跳转与状态切换正确`() {
        val segs = listOf(
            video(0, 3_000, id = "a"),
            video(0, 5_000, id = "b"),
            still(2_000, id = "c"),
        )
        assertEquals(3_000L, adjacentSeamMillis(segs, 0L, forward = true))
        assertEquals(0L, adjacentSeamMillis(segs, 0L, forward = false))
        assertEquals(8_000L, adjacentSeamMillis(segs, 3_000L, forward = true))
        assertEquals(0L, adjacentSeamMillis(segs, 3_000L, forward = false))
        assertEquals(3_000L, adjacentSeamMillis(segs, 4_500L, forward = false))
        assertEquals(8_000L, adjacentSeamMillis(segs, 4_500L, forward = true))
        assertEquals(8_000L, adjacentSeamMillis(segs, 10_000L, forward = false))
        assertEquals(10_000L, adjacentSeamMillis(segs, 10_000L, forward = true))

        val toggledDisabled = toggleSegmentDisabled(segs, 0)
        assertTrue((toggledDisabled[0] as ClipSegment.Video).disabled)
        val toggledStillDisabled = toggleSegmentDisabled(segs, 2)
        assertTrue((toggledStillDisabled[2] as ClipSegment.Still).disabled)
        val toggledRev = toggleSegmentReversed(segs, 1)
        assertTrue((toggledRev[1] as ClipSegment.Video).reversed)
        val toggledMuted = toggleSegmentMuted(segs, 0)
        assertTrue((toggledMuted[0] as ClipSegment.Video).muted)
    }

    @Test
    fun `导出计划跳过禁用片段并在倒放跨分段时逆序切出`() {
        val seg1 = tempFolder.newFile("seg_000.mp4")
        val seg2 = tempFolder.newFile("seg_001.mp4")

        val projectWithDisabled = ClipProject(
            name = "skip-disabled",
            segments = listOf(
                video(0, 3_000, disabled = false, id = "v1"),
                video(3_000, 6_000, disabled = true, id = "v2"),
                video(6_000, 10_000, disabled = false, id = "v3"),
            ),
        )
        val ready = planExport(projectWithDisabled) {
            ClipMaterial(listOf(MaterialPart(seg1, 0, 12_000)))
        } as ExportPlan.Ready
        assertEquals(2, ready.slices.size)
        assertEquals(7_000L, ready.filmMillis)
        assertEquals(0L, ready.slices[0].atMillis)
        assertEquals(3_000L, ready.slices[1].atMillis)

        // includeDisabled = true 时保留全部 3 段（供单段识别等内部用途）
        val readyWithDisabled = planExport(
            projectWithDisabled,
            { ClipMaterial(listOf(MaterialPart(seg1, 0, 12_000))) },
            includeDisabled = true,
        ) as ExportPlan.Ready
        assertEquals(3, readyWithDisabled.slices.size)
        assertEquals(10_000L, readyWithDisabled.filmMillis)

        // 全部片段被禁用时，默认导出被阻止
        val allDisabled = ClipProject(
            name = "all-off",
            segments = listOf(video(0, 3_000, disabled = true)),
        )
        val blocked = planExport(allDisabled) {
            ClipMaterial(listOf(MaterialPart(seg1, 0, 5_000)))
        }
        assertTrue(blocked is ExportPlan.Blocked)

        // 倒放跨分段：先出 seg2 的 [0..3000]，再出 seg1 的 [3000..5000]
        val revCrossProject = ClipProject(
            name = "rev-cross",
            segments = listOf(video(3_000, 8_000, reversed = true)),
        )
        val revPlan = planExport(revCrossProject) {
            ClipMaterial(listOf(MaterialPart(seg1, 0, 5_000), MaterialPart(seg2, 5_000, 9_000)))
        } as ExportPlan.Ready
        assertEquals(2, revPlan.slices.size)
        assertEquals(seg2, revPlan.slices[0].file)
        assertEquals(0L, revPlan.slices[0].inMillis)
        assertEquals(3_000L, revPlan.slices[0].outMillis)
        assertEquals(0L, revPlan.slices[0].atMillis)
        assertTrue(revPlan.slices[0].reversed)

        assertEquals(seg1, revPlan.slices[1].file)
        assertEquals(3_000L, revPlan.slices[1].inMillis)
        assertEquals(5_000L, revPlan.slices[1].outMillis)
        assertEquals(3_000L, revPlan.slices[1].atMillis)
        assertTrue(revPlan.slices[1].reversed)
    }

    @Test
    fun `FFmpeg 滤镜图为倒放切片注入 reverse 与 areverse`() {
        val file = File("dummy.mp4")
        val plan = ExportPlan.Ready(
            slices = listOf(
                ExportSlice(file, 0, 4_000, 0, reversed = true, muted = false),
                ExportSlice(file, 0, 2_000, 4_000, reversed = true, muted = true),
            ),
            filmMillis = 6_000L,
            notes = emptyList(),
            estimatedBytes = 0L,
        )
        val shapes = listOf(
            SliceShape(1280, 720, 30.0, hasVideo = true, hasAudio = true),
            SliceShape(1280, 720, 30.0, hasVideo = true, hasAudio = true),
        )
        val canvas = canvasOf(shapes)
        val args = buildExportArgs(plan, shapes, canvas, GpuEncoder.CPU, File("out.mp4.tmp"))
        val filter = args[args.indexOf("-filter_complex") + 1]
        assertTrue("切片 0 应包含视频倒放滤镜：$filter", filter.contains("[0:v]reverse,"))
        assertTrue("切片 1 应包含视频倒放滤镜：$filter", filter.contains("[1:v]reverse,"))
        assertTrue("切片 0 未静音应包含 areverse 音频滤镜：$filter", filter.contains(",areverse,"))
        assertEquals("静音切片应改走静音源而不再注入多余 areverse：$filter", 1, Regex("\\bareverse\\b").findAll(filter).count())
    }

    @Test
    fun `穿梭倍速 倒放坐标反算与无缝预览判断正确`() {
        // J/K/L 倍速台阶
        assertEquals(1f, nextShuttleSpeed(0f, +1), 0.001f)
        assertEquals(2f, nextShuttleSpeed(1f, +1), 0.001f)
        assertEquals(4f, nextShuttleSpeed(2f, +1), 0.001f)
        assertEquals(4f, nextShuttleSpeed(4f, +1), 0.001f)
        assertEquals(-1f, nextShuttleSpeed(0f, -1), 0.001f)
        assertEquals(-2f, nextShuttleSpeed(-1f, -1), 0.001f)
        assertEquals(-4f, nextShuttleSpeed(-2f, -1), 0.001f)

        // 倒放片段从 outMillis 往 inMillis 反算本地坐标（含 2x 倍速）
        val revSlice = ExportSlice(File("a.mp4"), inMillis = 1_000, outMillis = 9_000, atMillis = 0, speed = 2f, reversed = true)
        assertEquals(9_000L, computeScrubLocalMillis(0L, revSlice))
        assertEquals(7_000L, computeScrubLocalMillis(1_000L, revSlice))
        assertEquals(1_000L, computeScrubLocalMillis(4_000L, revSlice))

        val normalA = ExportSlice(File("a.mp4"), inMillis = 0, outMillis = 2_000, atMillis = 0, reversed = false)
        val normalB = ExportSlice(File("a.mp4"), inMillis = 2_000, outMillis = 4_000, atMillis = 2_000, reversed = false)
        assertTrue(canContinueSeamlessSlice(normalA, normalB))
        assertFalse(canContinueSeamlessSlice(normalA.copy(reversed = true), normalB.copy(reversed = true)))
        assertFalse(canContinueSeamlessSlice(normalA, normalB.copy(reversed = true)))
    }

    @Test
    fun `editorExportSegmentsForRange 对倒放与倍速视频按标记区间逆向截取`() {
        val revSeg = video(1_000, 9_000, reversed = true, speed = 2f)
        assertEquals(4_000L, revSeg.durationMillis)

        // 标记输出时间轴 [500, 2500] -> 倒放从出点 9000 倒扣 1000..5000，对应源区间 [4000, 8000]
        val mid = editorExportSegmentsForRange(listOf(revSeg), 500L, 2_500L)
        assertEquals(1, mid.size)
        val sliced = mid[0] as ClipSegment.Video
        assertEquals(4_000L, sliced.inMillis)
        assertEquals(8_000L, sliced.outMillis)
        assertTrue(sliced.reversed)
        assertEquals(2f, sliced.speed, 0.001f)

        val full = editorExportSegmentsForRange(listOf(revSeg), 0L, 4_000L)
        assertEquals(1_000L, (full[0] as ClipSegment.Video).inMillis)
        assertEquals(9_000L, (full[0] as ClipSegment.Video).outMillis)
    }

    @Test
    fun `resizeSegment 对倒放视频左右手柄分别调整出点与入点`() {
        val revSeg = video(2_000, 8_000, reversed = true, speed = 1f)

        // 左边缘内收 1.5s -> 减小 outMillis 至 6500，inMillis 保持 2000
        val trimLeftIn = resizeSegment(revSeg, TrimEdge.LEFT, deltaMillis = 1_500L, maxOutMillis = 9_000L) as ClipSegment.Video
        assertEquals(2_000L, trimLeftIn.inMillis)
        assertEquals(6_500L, trimLeftIn.outMillis)

        // 左边缘外扩超出上限 -> 夹到 maxOutMillis = 9000
        val expandLeftOut = resizeSegment(revSeg, TrimEdge.LEFT, deltaMillis = -3_000L, maxOutMillis = 9_000L) as ClipSegment.Video
        assertEquals(2_000L, expandLeftOut.inMillis)
        assertEquals(9_000L, expandLeftOut.outMillis)

        // 右边缘内收 1.5s -> 增大 inMillis 至 3500，outMillis 保持 8000
        val trimRightIn = resizeSegment(revSeg, TrimEdge.RIGHT, deltaMillis = -1_500L) as ClipSegment.Video
        assertEquals(3_500L, trimRightIn.inMillis)
        assertEquals(8_000L, trimRightIn.outMillis)

        // 右边缘外扩至素材零点 -> 夹到 0
        val expandRightOut = resizeSegment(revSeg, TrimEdge.RIGHT, deltaMillis = 5_000L) as ClipSegment.Video
        assertEquals(0L, expandRightOut.inMillis)
        assertEquals(8_000L, expandRightOut.outMillis)
    }

    @Test
    fun `remapSubtitlesForEnabledSegments 跳过禁用片段并紧缩后续字幕时间戳`() {
        val segs = listOf(
            video(0, 3_000, disabled = false, id = "s1"),
            video(3_000, 7_000, disabled = true, id = "s2"),
            video(7_000, 12_000, disabled = false, id = "s3"),
        )
        val cues = listOf(
            SubtitleCue(1_000, 2_000, "第一段字幕"),
            SubtitleCue(4_000, 5_000, "被禁用片段内字幕"),
            SubtitleCue(6_500, 8_500, "跨接缝字幕"),
            SubtitleCue(9_000, 10_000, "后续字幕"),
        )
        val mapped = remapSubtitlesForEnabledSegments(cues, segs)
        assertEquals(3, mapped.size)
        assertEquals(1_000L to 2_000L, mapped[0].startMillis to mapped[0].endMillis)
        // [6500..7000) 在禁用段被切掉，保留 [7000..8500) 并紧凑前移 4000ms 到 [3000..4500)
        assertEquals(3_000L to 4_500L, mapped[1].startMillis to mapped[1].endMillis)
        assertEquals(5_000L to 6_000L, mapped[2].startMillis to mapped[2].endMillis)
    }

    @Test
    fun `倒放切片的弹幕与字幕均按逆序对齐`() {
        val fakeDir = tempFolder.newFolder("rev-session")
        val fakeFile = File(fakeDir, "part.mp4")
        val revSlice1x = ExportSlice(fakeFile, inMillis = 1_000, outMillis = 5_000, atMillis = 0, reversed = true, speed = 1f)
        val items = listOf(
            DanmakuItem(atMillis = 2_000, text = "普通弹幕", user = "u", uid = 1L),
            DanmakuItem(atMillis = 1_500, text = "SC留言", user = "s", uid = 2L, kind = DanmakuKind.SUPER_CHAT, holdMillis = 1_000),
        )
        val projected = projectSliceDanmakuItems(
            slices = listOf(revSlice1x),
            sessionDirOf = { fakeDir },
            reader = { items },
            durationOf = { 6_000L },
        )
        val normal = projected.first { it.kind == DanmakuKind.CHAT }
        val sc = projected.first { it.kind == DanmakuKind.SUPER_CHAT }
        assertEquals(3_000L, normal.atMillis)
        assertEquals(2_500L, sc.atMillis)
        assertEquals(1_000L, sc.holdMillis)

        val cues = listOf(SubtitleCue(1_500, 2_500, "原句"))
        val sub1x = mapSliceSubtitles(listOf(revSlice1x)) { cues }
        assertEquals(2_500L, sub1x.single().startMillis)
        assertEquals(3_500L, sub1x.single().endMillis)

        val revSlice2x = revSlice1x.copy(speed = 2f)
        val sub2x = mapSliceSubtitles(listOf(revSlice2x)) { cues }
        assertEquals(1_250L, sub2x.single().startMillis)
        assertEquals(1_750L, sub2x.single().endMillis)
    }

    @Test
    fun `editorExportSegmentsForRange 截断首尾时自动清除被截断端的淡入淡出与转场`() {
        val seg = video(0, 10_000).copy(
            fadeInMillis = 2_000L,
            fadeOutMillis = 2_000L,
            audioFadeInMillis = 1_500L,
            audioFadeOutMillis = 1_500L,
            transitionOut = ClipTransition(ClipTransitionType.DISSOLVE, 600L),
        )
        // 截掉开头 3s 与末尾 2s，仅取中段 [3s, 8s]：首尾淡入淡出与转场均应清零
        val mid = editorExportSegmentsForRange(listOf(seg), 3_000L, 8_000L).single() as ClipSegment.Video
        assertEquals(0L, mid.fadeInMillis)
        assertEquals(0L, mid.fadeOutMillis)
        assertEquals(0L, mid.audioFadeInMillis)
        assertEquals(0L, mid.audioFadeOutMillis)
        assertNull(mid.transitionOut)

        // 保留开头 [0s, 5s]：仅保留淡入，清零淡出与转场
        val head = editorExportSegmentsForRange(listOf(seg), 0L, 5_000L).single() as ClipSegment.Video
        assertEquals(2_000L, head.fadeInMillis)
        assertEquals(0L, head.fadeOutMillis)
        assertEquals(1_500L, head.audioFadeInMillis)
        assertEquals(0L, head.audioFadeOutMillis)
        assertNull(head.transitionOut)

        // 保留末尾 [6s, 10s]：仅保留淡出与转场，清零淡入
        val tail = editorExportSegmentsForRange(listOf(seg), 6_000L, 10_000L).single() as ClipSegment.Video
        assertEquals(0L, tail.fadeInMillis)
        assertEquals(2_000L, tail.fadeOutMillis)
        assertEquals(0L, tail.audioFadeInMillis)
        assertEquals(1_500L, tail.audioFadeOutMillis)
        assertEquals(ClipTransitionType.DISSOLVE, tail.transitionOut?.type)
    }
}
