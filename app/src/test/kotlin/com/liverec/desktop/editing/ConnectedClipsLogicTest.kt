package com.liverec.desktop.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectedClipsLogicTest {

    private fun videoSeg(id: String, durationMs: Long): ClipSegment.Video = ClipSegment.Video(
        id = id,
        source = ClipSource.file("media/$id.mp4"),
        range = ClipRange(0L, durationMs),
    )

    @Test
    fun `moving main segment carries connected audio text pip and marker`() {
        val a = videoSeg("A", 5_000L)
        val b = videoSeg("B", 4_000L)
        val project = ClipProject(
            name = "fcp-move",
            segments = listOf(a, b),
            audioSegments = listOf(
                ClipAudioSegment(id = "au1", source = ClipSource.file("media/bgm.mp3"), range = ClipRange(0L, 3_000L), startAtMillis = 6_000L, anchorSegmentId = "B", anchorOffsetMillis = 1_000L),
            ),
            textOverlays = listOf(
                ClipTextOverlay(id = "tx1", text = "Hello", startAtMillis = 2_000L, anchorSegmentId = "A", anchorOffsetMillis = 2_000L),
            ),
            pipOverlays = listOf(
                ClipPipOverlay(id = "pp1", source = ClipSource.file("media/logo.png"), startAtMillis = 5_500L),
            ),
            markers = listOf(
                ClipMarker(id = "mk1", atMillis = 7_000L, label = "高能"),
            ),
        )

        val reordered = reorderSegments(project.segments, 1, 0) // [B (0..4s), A (4..9s)]
        val next = remapConnectedClipsForProject(project, reordered, MainEditKind.MOVE)

        assertEquals(1_000L, next.audioSegments.first().startAtMillis)
        assertEquals("B", next.audioSegments.first().anchorSegmentId)
        assertEquals(6_000L, next.textOverlays.first().startAtMillis)
        assertEquals("A", next.textOverlays.first().anchorSegmentId)
        // 未显式绑定的画中画与标记也隐式跟随所在主片段 B 移动
        assertEquals(500L, next.pipOverlays.first().startAtMillis)
        assertEquals(2_000L, next.markers.first().atMillis)
    }

    @Test
    fun `deleting main segment shifts downstream clips and safely unanchors deleted host`() {
        val a = videoSeg("A", 5_000L)
        val b = videoSeg("B", 3_000L)
        val c = videoSeg("C", 4_000L)
        val project = ClipProject(
            name = "fcp-delete",
            segments = listOf(a, b, c),
            audioSegments = listOf(
                ClipAudioSegment(id = "auB", source = ClipSource.file("media/sfx.wav"), range = ClipRange(0L, 1_000L), startAtMillis = 6_000L, anchorSegmentId = "B", anchorOffsetMillis = 1_000L),
                ClipAudioSegment(id = "auC", source = ClipSource.file("media/bgm.mp3"), range = ClipRange(0L, 2_000L), startAtMillis = 9_000L, anchorSegmentId = "C", anchorOffsetMillis = 1_000L),
            ),
        )

        val next = remapConnectedClipsForProject(project, deleteSegment(project.segments, 1), MainEditKind.DELETE)
        val auB = next.audioSegments.first { it.id == "auB" }
        val auC = next.audioSegments.first { it.id == "auC" }
        // 被删宿主 B 上的音频不丢弃，停靠在折叠接缝 5000ms 并清空失效锚点
        assertEquals(5_000L, auB.startAtMillis)
        assertNull(auB.anchorSegmentId)
        // 下游宿主 C 上的音频随主轨前移 3s 到 6000ms
        assertEquals(6_000L, auC.startAtMillis)
        assertEquals("C", auC.anchorSegmentId)
    }

    @Test
    fun `splitting main segment reanchors right-half overlay to new right segment`() {
        val a = videoSeg("A", 10_000L)
        val project = ClipProject(
            name = "fcp-split",
            segments = listOf(a),
            textOverlays = listOf(
                ClipTextOverlay(id = "txL", text = "Left", startAtMillis = 2_000L, anchorSegmentId = "A", anchorOffsetMillis = 2_000L),
                ClipTextOverlay(id = "txR", text = "Right", startAtMillis = 7_000L, anchorSegmentId = "A", anchorOffsetMillis = 7_000L),
            ),
        )
        val pair = splitSegment(a, 5_000L)
        assertNotNull(pair)
        val next = remapConnectedClipsForProject(project, listOf(pair!!.first, pair.second), MainEditKind.SPLIT)
        val txL = next.textOverlays.first { it.id == "txL" }
        val txR = next.textOverlays.first { it.id == "txR" }
        assertEquals(pair.first.id, txL.anchorSegmentId)
        assertEquals(2_000L, txL.startAtMillis)
        assertEquals(pair.second.id, txR.anchorSegmentId)
        assertEquals(2_000L, txR.anchorOffsetMillis)
        assertEquals(7_000L, txR.startAtMillis)
    }

    @Test
    fun `connectedClipsFollow false keeps absolute timestamps untouched`() {
        val a = videoSeg("A", 5_000L)
        val b = videoSeg("B", 4_000L)
        val project = ClipProject(
            name = "fcp-off",
            segments = listOf(a, b),
            editorState = ClipEditorSessionState(connectedClipsFollow = false),
            textOverlays = listOf(
                ClipTextOverlay(id = "tx", text = "Stay", startAtMillis = 6_000L, anchorSegmentId = "B", anchorOffsetMillis = 1_000L),
            ),
        )
        val next = remapConnectedClipsForProject(project, deleteSegment(project.segments, 0), MainEditKind.DELETE)
        assertEquals(6_000L, next.textOverlays.first().startAtMillis)
        assertEquals("B", next.textOverlays.first().anchorSegmentId)
    }

    @Test
    fun `trim left adjusts connected clip offset so overlay stays on source frame`() {
        val a = videoSeg("A", 10_000L)
        val project = ClipProject(
            name = "fcp-trim-left",
            segments = listOf(a),
            markers = listOf(
                ClipMarker(id = "m1", atMillis = 6_000L, label = "爆点", anchorSegmentId = "A", anchorOffsetMillis = 6_000L),
            ),
        )
        val trimmed = resizeSegment(a, TrimEdge.LEFT, 2_000L, maxOutMillis = 10_000L)
        val next = remapConnectedClipsForProject(project, listOf(trimmed), MainEditKind.TRIM_LEFT)
        assertEquals(4_000L, next.markers.first().atMillis)
        assertEquals(4_000L, next.markers.first().anchorOffsetMillis)
    }

    @Test
    fun `anchor fields round trip in project json cleanly`() {
        val project = ClipProject(
            name = "anchor-json",
            segments = listOf(videoSeg("seg1", 8_000L)),
            editorState = ClipEditorSessionState(connectedClipsFollow = false),
            audioSegments = listOf(
                ClipAudioSegment(id = "au1", source = ClipSource.file("media/a.mp3"), range = ClipRange(0L, 2_000L), startAtMillis = 1_000L, anchorSegmentId = "seg1", anchorOffsetMillis = 1_000L),
            ),
            textOverlays = listOf(
                ClipTextOverlay(id = "tx1", text = "hi", startAtMillis = 2_000L, anchorSegmentId = "seg1", anchorOffsetMillis = 2_000L),
            ),
            pipOverlays = listOf(
                ClipPipOverlay(id = "pp1", source = ClipSource.file("media/p.png"), startAtMillis = 3_000L, anchorSegmentId = "seg1", anchorOffsetMillis = 3_000L),
            ),
            markers = listOf(
                ClipMarker(id = "m1", atMillis = 4_000L, label = "mark", anchorSegmentId = "seg1", anchorOffsetMillis = 4_000L),
            ),
        )
        val decoded = decodeClipProject(encodeClipProject(project))
        assertNotNull(decoded)
        assertTrue(!decoded!!.editorState.connectedClipsFollow)
        assertEquals("seg1", decoded.audioSegments.first().anchorSegmentId)
        assertEquals(2_000L, decoded.textOverlays.first().anchorOffsetMillis)
        assertEquals("seg1", decoded.pipOverlays.first().anchorSegmentId)
        assertEquals(4_000L, decoded.markers.first().anchorOffsetMillis)
    }

    @Test
    fun `inserting in middle of segment preserves right-half connected overlay`() {
        val a = videoSeg("A", 10_000L)
        val inserted = videoSeg("X", 3_000L)
        val project = ClipProject(
            name = "fcp-insert-mid",
            segments = listOf(a),
            textOverlays = listOf(
                ClipTextOverlay(id = "txL", text = "Before", startAtMillis = 2_000L, anchorSegmentId = "A", anchorOffsetMillis = 2_000L),
                ClipTextOverlay(id = "txR", text = "After", startAtMillis = 7_000L, anchorSegmentId = "A", anchorOffsetMillis = 7_000L),
            ),
        )
        val dropped = insertAtTime(project.segments, 5_000L, inserted)
        assertEquals(3, dropped.segments.size)
        val next = remapConnectedClipsForProject(project, dropped.segments, MainEditKind.INSERT)
        val txL = next.textOverlays.first { it.id == "txL" }
        val txR = next.textOverlays.first { it.id == "txR" }
        assertEquals(2_000L, txL.startAtMillis)
        assertEquals(dropped.segments[0].id, txL.anchorSegmentId)
        assertEquals(10_000L, txR.startAtMillis)
        assertEquals(dropped.segments[2].id, txR.anchorSegmentId)
    }

    @Test
    fun `speed scaling adjusts connected clip offset proportionally`() {
        val a = videoSeg("A", 10_000L)
        val project = ClipProject(
            name = "fcp-speed",
            segments = listOf(a),
            markers = listOf(
                ClipMarker(id = "m1", atMillis = 8_000L, label = "tail", anchorSegmentId = "A", anchorOffsetMillis = 8_000L),
            ),
        )
        val fast = a.copy(speed = 2f)
        val next = remapConnectedClipsForProject(project, listOf(fast), MainEditKind.SPEED_SCALE)
        assertEquals(4_000L, next.markers.first().atMillis)
        assertEquals(4_000L, next.markers.first().anchorOffsetMillis)
    }
}
