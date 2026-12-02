package com.liverec.desktop

import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.editing.ClipMaterial
import com.liverec.desktop.editing.ClipProject
import com.liverec.desktop.editing.ClipProjectStore
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.editing.EditingStorage
import com.liverec.desktop.editing.ExportPlan
import com.liverec.desktop.editing.ExportSlice
import com.liverec.desktop.editing.FilmOutcome
import com.liverec.desktop.editing.MIN_VIDEO_MILLIS
import com.liverec.desktop.editing.MaterialPart
import com.liverec.desktop.editing.TrimEdge
import com.liverec.desktop.editing.formatExportDoneMessage
import com.liverec.desktop.editing.planExport
import com.liverec.desktop.editing.resizeSegment
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.player.MediaProbe
import com.liverec.desktop.postprocess.MediaTimelineMap
import com.liverec.desktop.postprocess.MediaTimelineSpan
import com.liverec.desktop.postprocess.SessionMediaTimeline
import com.liverec.desktop.recorder.SegmentSpan
import com.liverec.desktop.translate.SubtitleCue
import com.liverec.desktop.translate.SubtitleStore
import com.liverec.desktop.translate.loadFileCues
import com.liverec.desktop.translate.mapSliceSubtitles
import com.liverec.desktop.ui.editing.EditorShortcut
import com.liverec.desktop.ui.editing.TimelineMetrics
import com.liverec.desktop.ui.editing.computePreviewSliceStart
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class Batch3EditingFixesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `WriteGate rejects stale reserved write and delete race`() {
        val store = ClipProjectStore(tmp.newFolder("projects"))
        val p0 = ClipProject(name = "initial")
        assertTrue(store.write("proj1", p0))

        val v1 = store.reserveWrite("proj1")!!
        val v2 = store.reserveWrite("proj1")!!
        assertTrue(v2 > v1)

        val p1 = ClipProject(name = "stale")
        val p2 = ClipProject(name = "latest")

        // Stale v1 must not overwrite newer reservation or report IO failure
        assertEquals(ClipProjectStore.WriteResult.SKIPPED_STALE, store.writeReserved("proj1", p1, v1))
        assertEquals("initial", store.read("proj1")?.name)

        // Matching latest v2 succeeds
        assertEquals(ClipProjectStore.WriteResult.WRITTEN, store.writeReserved("proj1", p2, v2))
        assertEquals("latest", store.read("proj1")?.name)

        // Delete invalidates previously reserved write so deleted project is not resurrected
        val v3 = store.reserveWrite("proj1")!!
        assertTrue(store.delete("proj1"))
        assertEquals(ClipProjectStore.WriteResult.SKIPPED_STALE, store.writeReserved("proj1", ClipProject(name = "zombie"), v3))
        assertNull(store.read("proj1"))
        assertFalse(store.dirOf("proj1").exists())
    }

    @Test
    fun `WriteGate reports FAILED when atomic target cannot be replaced`() {
        val store = ClipProjectStore(tmp.newFolder("projects-fail"))
        val dir = store.dirOf("proj_err")
        dir.mkdirs()
        // Non-empty directory at project.json blocks atomic replace
        val blocker = File(dir, ClipProjectStore.FILE_NAME).apply { mkdirs() }
        File(blocker, "nested.txt").writeText("lock")

        val v = store.reserveWrite("proj_err")!!
        val res = store.writeReserved("proj_err", ClipProject(name = "blocked"), v)
        assertEquals(ClipProjectStore.WriteResult.FAILED, res)
        assertFalse(res.ok)
    }

    @Test
    fun `SessionMediaTimeline tracks deleted segment gaps invalidates stale sidecar and aligns export and subtitles`() {
        val sessionDir = tmp.newFolder("session")
        val seg0 = File(sessionDir, "seg_000.flv").apply { writeBytes(ByteArray(32)) }
        val seg2 = File(sessionDir, "seg_002.flv").apply { writeBytes(ByteArray(32)) }
        val mp4 = File(sessionDir, "session.mp4").apply { writeBytes(ByteArray(128)) }

        val meta = SessionMeta(
            platform = PlatformId.BILIBILI,
            roomId = "123",
            startedAtMillis = 1000L,
            segments = listOf(
                SegmentSpan("seg_000.flv", startMillis = 0L, durationMillis = 10_000L),
                SegmentSpan("seg_001.flv", startMillis = 10_000L, durationMillis = 10_000L), // deleted from disk
                SegmentSpan("seg_002.flv", startMillis = 20_000L, durationMillis = 10_000L),
            ),
        )
        SessionMetaStore.write(sessionDir, meta)

        val map = SessionMediaTimeline.buildForSegments(meta, listOf(seg0, seg2)) { 0L }
        assertTrue(map.hasGaps)
        assertEquals(2, map.spans.size)
        assertEquals(20_000L, map.spans[1].sourceStartMillis)
        assertEquals(10_000L, map.spans[1].mediaStartMillis)

        assertTrue(SessionMediaTimeline.write(mp4, map))
        val loaded = SessionMediaTimeline.read(mp4)
        assertNotNull(loaded)
        assertEquals(map.spans, loaded!!.spans)

        // Coalesced parts map source [20s..30s] to media offset 10s
        val parts = loaded.coalescedMaterialParts(mp4)
        assertEquals(2, parts.size)
        assertEquals(0L, parts[0].mediaOffsetMillis)
        assertEquals(20_000L, parts[1].startMillis)
        assertEquals(10_000L, parts[1].mediaOffsetMillis)

        // Export plan cutting [22s..28s] emits media-time slice [12s..18s]
        val src = ClipSource.session("session")
        val project = ClipProject(
            name = "gap-clip",
            segments = listOf(ClipSegment.Video(source = src, range = ClipRange(22_000L, 28_000L))),
        )
        val plan = planExport(project) { ClipMaterial(parts, hasVideo = true) } as ExportPlan.Ready
        assertEquals(1, plan.slices.size)
        assertEquals(12_000L, plan.slices[0].inMillis)
        assertEquals(18_000L, plan.slices[0].outMillis)

        // Subtitles in deleted seg_001 are dropped; seg_002 cues shift -10s to align with session.mp4 media time
        SubtitleStore.replace(
            sessionDir,
            listOf(
                SubtitleCue(2_000L, 5_000L, "keep-0", "trans-0"),
                SubtitleCue(13_000L, 16_000L, "drop-1", "trans-1"),
                SubtitleCue(23_000L, 26_000L, "keep-2", "trans-2"),
            ),
        )
        val cuesInMedia = loadFileCues(mp4) { 0L }
        assertEquals(2, cuesInMedia.size)
        assertEquals(2_000L, cuesInMedia[0].startMillis)
        assertEquals("keep-2", cuesInMedia[1].source)
        assertEquals(13_000L, cuesInMedia[1].startMillis)
        assertEquals(16_000L, cuesInMedia[1].endMillis)

        // Mapped slice subtitles for [12s..18s] align to [1s..4s] on output timeline
        val sliceCues = mapSliceSubtitles(plan.slices)
        assertEquals(1, sliceCues.size)
        assertEquals(1_000L, sliceCues[0].startMillis)
        assertEquals(4_000L, sliceCues[0].endMillis)
        assertEquals("trans-2", sliceCues[0].translation)

        // copyTimeline propagates timeline to derived video
        val mkv = File(sessionDir, "session_sub.mkv").apply { writeBytes(ByteArray(256)) }
        assertTrue(SessionMediaTimeline.copyTimeline(mp4, mkv))
        assertNotNull(SessionMediaTimeline.read(mkv))

        // Overwriting mp4 invalidates sidecar
        mp4.writeBytes(ByteArray(200))
        assertNull(SessionMediaTimeline.read(mp4))
    }

    @Test
    fun `SessionMediaTimeline coalesces contiguous spans and boundary-crossing subtitles`() {
        val file = tmp.newFile("contiguous.mp4")
        val map = MediaTimelineMap(
            spans = listOf(
                MediaTimelineSpan("seg_000", 0L, 10_000L, 0L, 10_000L),
                MediaTimelineSpan("seg_001", 10_000L, 20_000L, 10_000L, 20_000L),
            ),
        )
        assertFalse(map.hasGaps)
        val parts = map.coalescedMaterialParts(file)
        assertEquals(1, parts.size)
        assertEquals(MaterialPart(file, 0L, 20_000L, 0L), parts[0])

        val mappedCues = map.mapSourceToMedia(listOf(SubtitleCue(9_000L, 11_000L, "across", "跨越")))
        assertEquals(listOf(SubtitleCue(9_000L, 11_000L, "across", "跨越")), mappedCues)
    }

    @Test
    fun `resizeSegment right trim respects maxOutMillis upper bound`() {
        val src = ClipSource.file("clip.mp4")
        val seg = ClipSegment.Video(source = src, range = ClipRange(1_000L, 8_000L))

        val clamped = resizeSegment(seg, TrimEdge.RIGHT, deltaMillis = 5_000L, maxOutMillis = 10_000L) as ClipSegment.Video
        assertEquals(10_000L, clamped.outMillis)

        val shrunk = resizeSegment(clamped, TrimEdge.RIGHT, deltaMillis = -9_500L, maxOutMillis = 10_000L) as ClipSegment.Video
        assertEquals(1_000L + MIN_VIDEO_MILLIS, shrunk.outMillis)
    }

    @Test
    fun `dropTimeForPointer includes track horizontal scroll offset`() {
        val timeMs = TimelineMetrics.dropTimeForPointer(
            pointerX = 250f,
            trackLeftPx = 100f,
            scrollPx = 300f,
            pxPerSecond = 10f,
        )
        // (250 - 100 + 300) / 10 * 1000 = 45_000 ms
        assertEquals(45_000L, timeMs)
    }

    @Test
    fun `formatExportDoneMessage preserves warning notes`() {
        val dummy = tmp.newFile("out.mp4")
        assertEquals("已完成", formatExportDoneMessage(FilmOutcome.Done(dummy, 100L, 1000L, emptyList())))
        assertEquals(
            "已完成（硬件加速失败，已切回 CPU 编码；字幕压制已跳过）",
            formatExportDoneMessage(FilmOutcome.Done(dummy, 100L, 1000L, listOf("硬件加速失败，已切回 CPU 编码", "字幕压制已跳过"))),
        )
    }

    @Test
    fun `computePreviewSliceStart maintains per-slice cursor without cold-start drift`() {
        val (sliceStartAt, localIn) = computePreviewSliceStart(
            cursorMillis = 12_500L,
            sliceAtMillis = 10_000L,
            sliceInMillis = 2_000L,
            sliceDurationMillis = 8_000L,
        )
        assertEquals(12_500L, sliceStartAt)
        assertEquals(4_500L, localIn)

        val (clampedEndAt, localAtEnd) = computePreviewSliceStart(
            cursorMillis = 25_000L,
            sliceAtMillis = 10_000L,
            sliceInMillis = 2_000L,
            sliceDurationMillis = 8_000L,
        )
        assertEquals(18_000L, clampedEndAt)
        assertEquals(10_000L, localAtEnd)
    }

    @Test
    fun `EditorShortcut Esc exits text editing first and leaves editor when not editing`() {
        assertEquals(
            EditorShortcut.EXIT_TEXT_EDIT,
            EditorShortcut.resolve("Escape", ctrl = false, shift = false, textEditing = true),
        )
        assertNull(EditorShortcut.resolve("Spacebar", ctrl = false, shift = false, textEditing = true))
        assertEquals(
            EditorShortcut.BACK,
            EditorShortcut.resolve("Escape", ctrl = false, shift = false, textEditing = false),
        )
    }

    @Test
    fun `MediaProbe parses rotation metadata and swaps portrait display dimensions`() {
        val sideDataStream = JSONObject(
            """{"width":1920,"height":1080,"side_data_list":[{"side_data_type":"Display Matrix","rotation":-90}]}""",
        )
        assertEquals(270, MediaProbe.parseVideoRotation(sideDataStream))
        assertEquals(1080 to 1920, MediaProbe.effectiveDisplayDimensions(1920, 1080, MediaProbe.parseVideoRotation(sideDataStream)))

        val tagRotateStream = JSONObject("""{"width":1920,"height":1080,"tags":{"rotate":"90"}}""")
        assertEquals(90, MediaProbe.parseVideoRotation(tagRotateStream))
        assertEquals(1080 to 1920, MediaProbe.effectiveDisplayDimensions(1920, 1080, 90))

        val upsideDownStream = JSONObject("""{"width":1920,"height":1080,"tags":{"rotate":"180"}}""")
        assertEquals(180, MediaProbe.parseVideoRotation(upsideDownStream))
        assertEquals(1920 to 1080, MediaProbe.effectiveDisplayDimensions(1920, 1080, 180))
    }

    @Test
    fun `TimelineSubtitles returns early when legacy FLV session has no subtitles and scales speed plus coalesces boundary cues`() {
        val dir = tmp.newFolder("legacy-no-sub")
        SessionMetaStore.write(dir, SessionMeta(PlatformId.BILIBILI, "99", 1000L))
        val seg0 = File(dir, "seg_000.flv").apply { writeText("a") }
        val seg1 = File(dir, "seg_001.flv").apply { writeText("b") }
        var probeCalled = false
        val emptyCues = loadFileCues(seg0) {
            probeCalled = true
            0L
        }
        assertTrue(emptyCues.isEmpty())
        assertFalse("无字幕旧录播必须直接早退，不能触发无意义的 ffprobe", probeCalled)

        // 倍速缩放 + 跨段边界相邻同文案自动合并
        val slices = listOf(
            ExportSlice(seg0, inMillis = 0L, outMillis = 4_000L, atMillis = 0L, speed = 2.0f),
            ExportSlice(seg1, inMillis = 0L, outMillis = 4_000L, atMillis = 2_000L, speed = 2.0f),
        )
        val mapped = mapSliceSubtitles(slices) { f ->
            if (f == seg0) listOf(SubtitleCue(2_000L, 4_000L, "跨段字幕", "cross"))
            else listOf(SubtitleCue(0L, 2_000L, "跨段字幕", "cross"))
        }
        assertEquals(1, mapped.size)
        assertEquals(1_000L, mapped[0].startMillis)
        assertEquals(3_000L, mapped[0].endMillis)
        assertEquals("跨段字幕", mapped[0].source)
        assertEquals("cross", mapped[0].translation)
    }

    @Test
    fun `EditingStorage projects returns shared singleton store across callers`() {
        val recRoot = tmp.newFolder("rec-singleton")
        val a = EditingStorage.projects(recRoot)
        val b = EditingStorage.projects(recRoot)
        assertSame(a, b)
    }
}
