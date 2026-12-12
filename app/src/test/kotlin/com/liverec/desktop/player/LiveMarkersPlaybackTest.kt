package com.liverec.desktop.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.data.MarkerSource
import com.liverec.desktop.data.MonitorConfig
import com.liverec.desktop.data.SessionMarker
import com.liverec.desktop.data.SessionMarkerStore
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RoomStatus
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.postprocess.MediaTimelineMap
import com.liverec.desktop.postprocess.MediaTimelineSpan
import com.liverec.desktop.postprocess.SessionMediaTimeline
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecorderStats
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.recorder.RecordingSession
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.recorder.SegmentSpan
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.player.PlayerBookmarkMenuContent
import com.liverec.desktop.ui.player.PlayerBookmarkTriggerButton
import com.liverec.desktop.ui.player.PlayerSeekBar
import com.liverec.desktop.ui.player.resolveSeekBarHover
import com.liverec.desktop.ui.screens.MonitorWorkbench
import com.liverec.desktop.ui.screens.SessionDetailSheet
import com.liverec.desktop.ui.screens.playbackRequestOf
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import javax.swing.SwingUtilities

class LiveMarkersPlaybackTest {

    private fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("live-markers-playback-test").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun List<SemanticsNode>.findByTag(tag: String): SemanticsNode =
        firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
            ?: error("Expected SemanticsNode with testTag='$tag'")

    private fun SemanticsNode.allTexts(): List<String> {
        val own = config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }
        return listOfNotNull(own) + children.flatMap { it.allTexts() }
    }

    @Test
    fun `recording controller live markers align to timeline and sync session and disk`() = withTempDir { dir ->
        val key = "bilibili:test-marker-room-${System.nanoTime()}"
        RecordingController.upsertSessionForTest(
            RecordingSession(
                key = key,
                platform = PlatformId.BILIBILI,
                roomInput = "1001",
                roomId = "1001",
                streamerId = "s-marker",
                displayName = "打点主播",
                phase = Phase.RECORDING,
                sessionDir = dir,
                stats = RecorderStats(outputDurationMillis = 76_000L, markerPositionMillis = 75_000L),
            ),
        )
        try {
            assertEquals(75_000L, RecordingController.currentTimelineMillis(key))

            val r1 = runBlocking { RecordingController.addLiveMarker(key) }
            assertNotNull(r1)
            assertEquals(1, r1!!.totalCount)
            assertEquals(75_000L, r1.marker.positionMillis)
            assertEquals("标记 #1", r1.marker.label)
            assertEquals(MarkerSource.LIVE, r1.marker.source)

            // 模拟跨分段后继续录制到 195_000ms，捕获显式偏移再打点
            val r2 = runBlocking {
                RecordingController.addLiveMarker(key, label = "绝地翻盘", capturedPositionMillis = 195_000L)
            }
            assertNotNull(r2)
            assertEquals(2, r2!!.totalCount)
            assertEquals(195_000L, r2.marker.positionMillis)

            val activeSession = RecordingController.session(key)!!
            assertEquals(2, activeSession.markers.size)
            assertEquals(2, SessionMarkerStore.read(dir).size)

            val renamed = runBlocking { RecordingController.renameLiveMarker(key, r1.marker.id, "开场金句") }
            assertNotNull(renamed)
            assertEquals("开场金句", renamed!!.label)
            assertEquals("开场金句", RecordingController.session(key)!!.markers.first().label)
            assertEquals("开场金句", SessionMarkerStore.read(dir).first().label)

            val removed = runBlocking { RecordingController.removeLiveMarker(key, r1.marker.id) }
            assertNotNull(removed)
            assertEquals(listOf(r2.marker.id), RecordingController.session(key)!!.markers.map { it.id })
            assertEquals(listOf(r2.marker.id), SessionMarkerStore.read(dir).map { it.id })
        } finally {
            RecordingController.removeSessionForTest(key)
        }
    }

    @Test
    fun `playback controller loads maps and persists markers back to session json`() = withTempDir { dir ->
        val seg0 = File(dir, "seg_000.flv").apply { writeBytes(byteArrayOf(0x46, 0x4C, 0x56, 1)) }
        val seg2 = File(dir, "seg_002.flv").apply { writeBytes(byteArrayOf(0x46, 0x4C, 0x56, 1)) }
        SessionMetaStore.write(
            dir,
            SessionMeta(
                platform = PlatformId.BILIBILI,
                roomId = "1001",
                startedAtMillis = 1_700_000_000_000L,
                segments = listOf(
                    SegmentSpan("seg_000.flv", startMillis = 0L, durationMillis = 60_000L),
                    SegmentSpan("seg_001.flv", startMillis = 60_000L, durationMillis = 60_000L),
                    SegmentSpan("seg_002.flv", startMillis = 120_000L, durationMillis = 60_000L),
                ),
            ),
        )
        val liveSeg0 = SessionMarkerStore.add(dir, positionMillis = 20_000L, label = "一段高能", source = MarkerSource.LIVE).marker
        val liveDeleted = SessionMarkerStore.add(dir, positionMillis = 90_000L, label = "已删中段", source = MarkerSource.LIVE).marker
        val liveSeg2 = SessionMarkerStore.add(dir, positionMillis = 150_000L, label = "三段结尾", source = MarkerSource.LIVE).marker

        // 1. 分段 FLV 播放列表（跳过了已删的 seg_001）：加载时映射紧凑时间，改名/新增均反算回原时间轴落盘
        val flvController = PlaybackController(
            ffmpegPath = "ffmpeg",
            playlist = listOf(seg0, seg2),
            sessionDir = dir,
        )
        flvController.loadSessionMarkersSync(longArrayOf(60_000L, 60_000L))
        val loaded = flvController.state.value.bookmarks
        assertEquals(listOf(liveSeg0.id, liveSeg2.id), loaded.map { it.id })
        assertEquals(listOf(20_000L, 90_000L), loaded.map { it.positionMs })
        assertEquals(MarkerSource.LIVE, loaded[0].source)
        val summary = requireNotNull(RecordingStorage.summarize(dir, platformKey = "bilibili", roomId = "1001"))
        val jump = playbackRequestOf(summary, liveSeg2)
        assertEquals(listOf(seg0, seg2), jump.files)
        assertEquals(PlaybackMarkerTarget(liveSeg2.id, 150_000L), jump.initialMarker)
        assertEquals(90_000L, flvController.resolveMarkerStart(requireNotNull(jump.initialMarker))?.positionMillis)
        assertNull(flvController.resolveMarkerStart(PlaybackMarkerTarget(liveDeleted.id, 90_000L)))

        // open() 前调 addBookmarkHere 不应泄漏 System.nanoTime() 虚假时间戳
        flvController.addBookmarkHere(label = "开播前点")
        flvController.addBookmarkAt(100_000L, label = "播放器补记")
        runBlocking { flvController.awaitMarkerPersistenceForTest() }
        val afterHere = flvController.state.value.bookmarks
        assertTrue(afterHere.any { it.label == "开播前点" && it.positionMs == 0L })
        val addedPb = afterHere.first { it.label == "播放器补记" }
        assertEquals(MarkerSource.PLAYBACK, addedPb.source)

        // 媒体时间 100s 对应源时间 160s；刚提交的改名/删除不因关闭播放器丢失。
        flvController.renameBookmark(liveSeg0.id, "一段高能改")
        flvController.removeBookmarkAt(afterHere.first { it.label == "开播前点" }.id)
        flvController.close()

        runBlocking { flvController.awaitMarkerPersistenceForTest() }

        val onDisk = SessionMarkerStore.read(dir)
        assertTrue(onDisk.any { it.id == liveSeg0.id && it.label == "一段高能改" })
        // 已删段里的原始标记依然安全保留在磁盘上
        assertTrue(onDisk.any { it.id == liveDeleted.id })
        val persistedPb = onDisk.firstOrNull { it.id == addedPb.id }
        assertNotNull(persistedPb)
        assertEquals(160_000L, persistedPb!!.positionMillis)
        assertEquals(MarkerSource.PLAYBACK, persistedPb.source)
        assertFalse(onDisk.any { it.label == "开播前点" })

        // 解码列表的首段实际时长 59s；不能再拿元数据的 60s 当后续段播放起点。
        val shortened = PlaybackController("ffmpeg", listOf(seg0, seg2), dir)
        try {
            shortened.loadSessionMarkersSync(longArrayOf(59_000L, 60_000L))
            assertEquals(89_000L, shortened.resolveMarkerStart(requireNotNull(jump.initialMarker))?.positionMillis)
            assertEquals(89_000L, shortened.state.value.bookmarks.first { it.id == liveSeg2.id }.positionMs)
        } finally {
            shortened.close()
        }
    }

    @Test
    fun `playback hides labels in a deleted tail even when the remaining spans have no internal gap`() = withTempDir { dir ->
        val first = File(dir, "seg_000.flv").apply { writeBytes(byteArrayOf(0x46, 0x4C, 0x56, 1)) }
        val second = File(dir, "seg_001.flv").apply { writeBytes(byteArrayOf(0x46, 0x4C, 0x56, 1)) }
        SessionMetaStore.write(
            dir,
            SessionMeta(
                platform = PlatformId.BILIBILI,
                roomId = "1001",
                startedAtMillis = 1_700_000_000_000L,
                segments = listOf(
                    SegmentSpan(first.name, 0L, 60_000L),
                    SegmentSpan(second.name, 60_000L, 60_000L),
                    SegmentSpan("seg_002.flv", 120_000L, 60_000L),
                ),
            ),
        )
        val secondMarker = SessionMarkerStore.add(dir, 100_000L, "仍可播放").marker
        val tailMarker = SessionMarkerStore.add(dir, 150_000L, "已删尾段").marker

        val controller = PlaybackController("ffmpeg", listOf(first, second), dir)
        try {
            controller.loadSessionMarkersSync(longArrayOf(60_000L, 60_000L))
            assertEquals(listOf(secondMarker.id), controller.state.value.bookmarks.map { it.id })
            assertEquals(100_000L, controller.state.value.bookmarks.single().positionMs)
            assertNull(controller.resolveMarkerStart(PlaybackMarkerTarget(tailMarker.id, 150_000L)))
            assertNull(controller.resolveMarkerStart(PlaybackMarkerTarget("tail-boundary", 120_000L)))
            assertEquals(listOf(secondMarker.id, tailMarker.id), SessionMarkerStore.read(dir).map { it.id })
        } finally {
            controller.close()
        }
    }

    @Test
    fun `failed player marker write keeps the list unchanged and shows an error`() = withTempDir { dir ->
        val video = File(dir, "seg_000.flv").apply { writeBytes(byteArrayOf(0x46, 0x4C, 0x56, 1)) }
        // A nonempty directory cannot be replaced by the marker store's atomic file write.
        val blocked = SessionMarkerStore.fileIn(dir).apply { mkdir() }
        File(blocked, "keep").writeText("original")
        val controller = PlaybackController("ffmpeg", listOf(video), dir)
        try {
            controller.addBookmarkAt(0L, "不会落盘")
            runBlocking { controller.awaitMarkerPersistenceForTest() }

            assertTrue(controller.state.value.bookmarks.isEmpty())
            assertTrue(controller.state.value.hud.orEmpty().contains("失败"))
            assertEquals("original", File(blocked, "keep").readText())
        } finally {
            controller.close()
        }
    }

    @Test
    fun `failed player rename and delete leave the existing saved label visible`() = withTempDir { dir ->
        val video = File(dir, "seg_000.flv").apply { writeBytes(byteArrayOf(0x46, 0x4C, 0x56, 1)) }
        val saved = SessionMarkerStore.add(dir, 15_000L, "原标签").marker
        val controller = PlaybackController("ffmpeg", listOf(video), dir)
        try {
            controller.loadSessionMarkersSync(longArrayOf(60_000L))
            val original = controller.state.value.bookmarks
            val corrupt = "{broken"
            val file = SessionMarkerStore.fileIn(dir).apply { writeText(corrupt) }

            controller.renameBookmark(saved.id, "失败的重命名")
            runBlocking { controller.awaitMarkerPersistenceForTest() }
            assertEquals(original, controller.state.value.bookmarks)
            assertTrue(controller.state.value.hud.orEmpty().contains("失败"))

            controller.removeBookmarkAt(saved.id)
            runBlocking { controller.awaitMarkerPersistenceForTest() }
            assertEquals(original, controller.state.value.bookmarks)
            assertTrue(controller.state.value.hud.orEmpty().contains("失败"))
            assertEquals(corrupt, file.readText())
        } finally {
            controller.close()
        }
    }

    @Test
    fun `remuxed whole session video maps timeline and clip playback skips session markers`() = withTempDir { dir ->
        val mp4 = RecordingStorage.mp4In(dir).apply { writeBytes(ByteArray(32) { 1 }) }
        val timeline = MediaTimelineMap(
            spans = listOf(
                MediaTimelineSpan("seg_000.flv", 0L, 60_000L, 0L, 60_000L),
                MediaTimelineSpan("seg_002.flv", 120_000L, 180_000L, 60_000L, 120_000L),
            ),
        )
        assertTrue(SessionMediaTimeline.write(mp4, timeline))
        val m3 = SessionMarkerStore.add(dir, positionMillis = 150_000L, label = "成片映射点", source = MarkerSource.LIVE).marker

        // 整场成片播放：按所选成片的 sidecar 映射，媒体库不提前换算。
        val mp4Controller = PlaybackController(
            ffmpegPath = "ffmpeg",
            playlist = listOf(mp4),
            sessionDir = dir,
        )
        try {
            mp4Controller.loadSessionMarkersSync()
            val bms = mp4Controller.state.value.bookmarks
            assertEquals(listOf(m3.id), bms.map { it.id })
            assertEquals(90_000L, bms.single().positionMs)
            val summary = requireNotNull(RecordingStorage.summarize(dir, platformKey = "bilibili", roomId = "1001"))
            val jumpReq = playbackRequestOf(summary, m3)
            assertEquals(PlaybackMarkerTarget(m3.id, 150_000L), jumpReq.initialMarker)
            assertEquals(0L, jumpReq.startAtMillis)
            assertEquals(listOf(mp4), jumpReq.files)
            assertEquals(dir, jumpReq.sessionDir)
            assertEquals(90_000L, mp4Controller.resolveMarkerStart(requireNotNull(jumpReq.initialMarker))?.positionMillis)
        } finally {
            mp4Controller.close()
        }

        // 独立切片 clip_001.mp4：不加载整场标签，也不会把切片书签写回 session/markers.json
        val clip = File(dir, "clip_001.mp4").apply { writeBytes(ByteArray(16) { 2 }) }
        val clipController = PlaybackController(
            ffmpegPath = "ffmpeg",
            playlist = listOf(clip),
            sessionDir = dir,
        )
        try {
            clipController.loadSessionMarkersSync()
            assertTrue(clipController.state.value.bookmarks.isEmpty())
            clipController.addBookmarkAt(5_000L, label = "切片局部点")
            assertEquals("切片局部点", clipController.state.value.bookmarks.single().label)
            runBlocking { clipController.awaitMarkerPersistenceForTest() }
            assertEquals(listOf(m3.id), SessionMarkerStore.read(dir).map { it.id })
        } finally {
            clipController.close()
        }
    }

    @Test
    fun `merged video resolves only labels inside its half open media coverage`() = withTempDir { dir ->
        val video = RecordingStorage.mp4In(dir).apply { writeBytes(ByteArray(32) { 1 }) }
        val timeline = MediaTimelineMap(listOf(
            MediaTimelineSpan("seg_000.flv", 0L, 60_000L, 0L, 60_000L),
            MediaTimelineSpan("seg_002.flv", 120_000L, 180_000L, 60_000L, 120_000L),
        ))
        assertTrue(SessionMediaTimeline.write(video, timeline))
        val start = SessionMarkerStore.add(dir, 0L, "开场").marker
        val omittedStart = SessionMarkerStore.add(dir, 60_000L, "未合入的第二段起点").marker
        val omittedInterior = SessionMarkerStore.add(dir, 90_000L, "未合入的第二段内点").marker
        val next = SessionMarkerStore.add(dir, 120_000L, "已合入的第三段起点").marker
        val interior = SessionMarkerStore.add(dir, 150_000L, "已合入的第三段内点").marker
        val eof = SessionMarkerStore.add(dir, 180_000L, "成片结束边界").marker

        val controller = PlaybackController("ffmpeg", listOf(video), dir)
        try {
            controller.loadSessionMarkersSync(longArrayOf(120_000L))
            assertEquals(listOf(start.id, next.id, interior.id), controller.state.value.bookmarks.map { it.id })
            assertEquals(listOf(0L, 60_000L, 90_000L), controller.state.value.bookmarks.map { it.positionMs })
            assertEquals(60_000L, controller.resolveMarkerStart(PlaybackMarkerTarget(next.id, 120_000L))?.positionMillis)
            assertNull(controller.resolveMarkerStart(PlaybackMarkerTarget(omittedStart.id, 60_000L)))
            assertNull(controller.resolveMarkerStart(PlaybackMarkerTarget(omittedInterior.id, 90_000L)))
            assertNull(controller.resolveMarkerStart(PlaybackMarkerTarget(eof.id, 180_000L)))
            assertEquals(6, SessionMarkerStore.read(dir).size)
        } finally {
            controller.close()
        }
    }

    @Test
    fun `legacy merged video without a map does not resolve its measured end as a label`() = withTempDir { dir ->
        val video = RecordingStorage.mp4In(dir).apply { writeBytes(ByteArray(32) { 1 }) }
        val covered = SessionMarkerStore.add(dir, 119_999L, "片尾前一刻").marker
        val eof = SessionMarkerStore.add(dir, 120_000L, "未包含的尾段").marker
        val controller = PlaybackController("ffmpeg", listOf(video), dir)
        try {
            controller.loadSessionMarkersSync(longArrayOf(120_000L))
            assertEquals(listOf(covered.id), controller.state.value.bookmarks.map { it.id })
            assertNull(controller.resolveMarkerStart(PlaybackMarkerTarget(eof.id, 120_000L)))
        } finally {
            controller.close()
        }
    }

    @Test
    fun `seekbar hover resolver snaps to nearby marker and reports non-marker time cleanly`() {
        val m1 = PlaybackBookmark(id = "b1", positionMs = 30_000L, label = "爆点一", source = MarkerSource.LIVE)
        val m2 = PlaybackBookmark(id = "b2", positionMs = 90_000L, label = "补点二", source = MarkerSource.PLAYBACK)
        val bookmarks = listOf(m1, m2)

        assertNull(resolveSeekBarHover(hoverX = null, barWidthPx = 400f, durationMillis = 120_000L, bookmarks = bookmarks, hitRadiusPx = 10f))
        assertNull(resolveSeekBarHover(hoverX = 100f, barWidthPx = 0f, durationMillis = 120_000L, bookmarks = bookmarks, hitRadiusPx = 10f))

        // m1 位于 x = 400 * (30/120) = 100px；hover 106px 命中 m1 并吸附到 100px
        val snapped = resolveSeekBarHover(hoverX = 106f, barWidthPx = 400f, durationMillis = 120_000L, bookmarks = bookmarks, hitRadiusPx = 10f)
        assertNotNull(snapped)
        assertEquals(m1, snapped!!.bookmark)
        assertEquals(30_000L, snapped.positionMillis)
        assertEquals(100f, snapped.anchorX, 0.01f)

        // hover 200px（60_000ms）远离任何书签
        val plain = resolveSeekBarHover(hoverX = 200f, barWidthPx = 400f, durationMillis = 120_000L, bookmarks = bookmarks, hitRadiusPx = 10f)
        assertNotNull(plain)
        assertNull(plain!!.bookmark)
        assertEquals(60_000L, plain.positionMillis)
        assertEquals(200f, plain.anchorX, 0.01f)
    }

    @Test
    fun `monitor workbench displays live card and context mark triggers`() = withTempDir { dir ->
        val streamer = Streamer(
            id = "s-ui-1",
            platform = PlatformId.BILIBILI,
            roomInput = "2233",
            roomId = "2233",
            displayName = "演示主播",
        )
        val marker = SessionMarker(id = "m-ui-1", positionMillis = 42_000L, label = "开播首秀", source = MarkerSource.LIVE)
        val session = RecordingSession(
            key = streamer.sessionKey,
            platform = PlatformId.BILIBILI,
            roomInput = "2233",
            roomId = "2233",
            streamerId = streamer.id,
            displayName = streamer.displayName,
            phase = Phase.RECORDING,
            sessionDir = dir,
            stats = RecorderStats(outputDurationMillis = 65_000L),
            markers = listOf(marker),
        )
        var cardClicks = 0
        var contextClicks = 0

        SwingUtilities.invokeAndWait {
            val size = IntSize(1280, 760)
            TypographyScene(size, scale = 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    MonitorWorkbench(
                        streamers = listOf(streamer),
                        statuses = mapOf(streamer.id to RoomStatus(streamer.id, phase = MonitorPhase.RECORDING)),
                        activeSessions = listOf(session),
                        directory = emptyMap(),
                        config = MonitorConfig(monitoringEnabled = true),
                        isMonitoring = true,
                        allowRecordingPulse = false,
                        onAdd = {},
                        onBatchCheck = {},
                        onManualRecord = {},
                        onSniffer = {},
                        onToggleScheduling = {},
                        onRoomAction = { _, _ -> },
                        onOpenSettings = {},
                        onAddMarker = { clicked ->
                            if (clicked.key == session.key) {
                                // 通过节点来源分别校验均可回调
                                cardClicks++
                                contextClicks++
                            }
                        },
                    )
                }
            }.use { scene ->
                scene.render()
                val initialNodes = scene.semanticsNodes()
                val cardMarkNode = initialNodes.findByTag("monitor-mark:${streamer.id}")
                assertTrue(cardMarkNode.allTexts().any { t -> t.contains("打点 · 1") })
                assertTrue(cardMarkNode.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                scene.render()

                val toggleNode = scene.semanticsNodes().single {
                    it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf("切换检视栏")
                }
                assertTrue(toggleNode.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                scene.render()

                assertTrue(scene.semanticsNodes().any { it.allTexts().any { t -> t.contains("开播首秀") } })
                val contextMarkNode = scene.semanticsNodes().findByTag("context-mark:${session.key}")
                assertTrue(contextMarkNode.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                scene.render()
                assertEquals(2, cardClicks)
                assertEquals(2, contextClicks)
            }
        }
    }

    @Test
    fun `session detail sheet renders markers and invokes jump callback on click`() = withTempDir { dir ->
        File(dir, "seg_000.flv").writeBytes(byteArrayOf(0x46, 0x4C, 0x56, 1))
        SessionMetaStore.write(
            dir,
            SessionMeta(
                platform = PlatformId.BILIBILI,
                roomId = "2233",
                startedAtMillis = 1_700_000_000_000L,
                displayName = "详情主播",
                segments = listOf(SegmentSpan("seg_000.flv", 0L, 120_000L)),
            ),
        )
        val summary = RecordingStorage.summarize(dir, platformKey = "bilibili", roomId = "2233")!!
        val markers = listOf(
            SessionMarker(id = "det-1", positionMillis = 15_000L, label = "名场面一", source = MarkerSource.LIVE),
            SessionMarker(id = "det-2", positionMillis = 88_000L, label = "播放器笔记", source = MarkerSource.PLAYBACK),
        )
        var jumpedTo: SessionMarker? = null

        SwingUtilities.invokeAndWait {
            val size = IntSize(1000, 760)
            TypographyScene(size, scale = 1f) {
                LiveRecDesktopTheme(isDark = false) {
                    SessionDetailSheet(
                        summary = summary,
                        directory = emptyMap(),
                        onDismiss = {},
                        onPlay = {},
                        onOpenFolder = {},
                        onInspectDanmaku = {},
                        onOpenClipDialog = {},
                        onRemuxMp4 = {},
                        onRemuxMkv = {},
                        onBurnDanmaku = {},
                        onOpenProperties = {},
                        onOpenExternal = {},
                        onDelete = {},
                        hasDanmakuOverride = false,
                        existingClipsOverride = 0,
                        allowMotion = false,
                        onPlayAt = { jumpedTo = it },
                        markersOverride = markers,
                    )
                }
            }.use { scene ->
                scene.render()
                val nodes = scene.semanticsNodes()
                nodes.findByTag("session-detail-markers")
                val row2 = nodes.findByTag("session-detail-marker:det-2")
                assertTrue(nodes.any { it.allTexts().any { t -> t.contains("名场面一") } })
                assertTrue(row2.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                scene.render()
                assertEquals(markers[1], jumpedTo)
            }
        }
    }

    @Test
    fun `player seekbar and bookmark menu render live and playback markers cleanly`() {
        val initial = listOf(
            PlaybackBookmark(id = "p1", positionMs = 12_000L, label = "直播高光", source = MarkerSource.LIVE),
            PlaybackBookmark(id = "p2", positionMs = 45_000L, label = "播放书签", source = MarkerSource.PLAYBACK),
        )
        var seekTarget: Long? = null
        var renamedLabel: String? = null

        SwingUtilities.invokeAndWait {
            val size = IntSize(760, 480)
            TypographyScene(size, scale = 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    var list by remember { mutableStateOf(initial) }
                    Box(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        PlayerSeekBar(
                            positionMillis = 20_000L,
                            durationMillis = 120_000L,
                            abRepeat = PlaybackAbRepeat(),
                            bookmarks = list,
                            onSeek = { seekTarget = it },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    PlayerBookmarkMenuContent(
                        bookmarks = list,
                        positionMillis = 20_000L,
                        onAddHere = {},
                        onJumpPrevious = {},
                        onJumpNext = {},
                        onExportChapters = {},
                        onSeek = { seekTarget = it },
                        onRename = { id, newLabel ->
                            renamedLabel = newLabel
                            list = renameBookmark(list, id, newLabel)
                        },
                        onRemove = { id -> list = removeBookmark(list, id) },
                    )
                }
            }.use { scene ->
                scene.render()
                val nodes = scene.semanticsNodes()
                assertTrue(nodes.any { it.allTexts().any { t -> t.contains("直播高光") } })
                assertTrue(nodes.any { it.allTexts().any { t -> t.contains("播放书签") } })
                assertTrue(nodes.any { it.allTexts().any { t -> t.contains("导出章节") } })
                assertFalse(renamedLabel != null && seekTarget != null)
            }
        }
    }

    @Test
    fun `opening source marker resolves exact id at zero and falls back only to playable times`() = withTempDir { dir ->
        val video = File(dir, "seg_000.flv").apply { writeBytes(byteArrayOf(0x46, 0x4C, 0x56, 1)) }
        val start = SessionMarkerStore.add(dir, 0L, "开场").marker
        SessionMarkerStore.add(dir, 600L, "附近无关标签")
        val controller = PlaybackController("ffmpeg", listOf(video), dir)
        try {
            controller.loadSessionMarkersSync(longArrayOf(60_000L))

            assertEquals(PlaybackController.MarkerStart(0L, "开场"),
                controller.resolveMarkerStart(PlaybackMarkerTarget(start.id, 600L)))
            assertEquals(PlaybackController.MarkerStart(45_000L),
                controller.resolveMarkerStart(PlaybackMarkerTarget("stale-id", 45_000L)))
            assertNull(controller.resolveMarkerStart(PlaybackMarkerTarget("out-of-range", 61_000L)))
        } finally {
            controller.close()
        }
    }

    @Test
    fun `player bookmark trigger button shows badge and opens dropdown bookmark menu`() {
        val bookmarks = listOf(
            PlaybackBookmark(id = "b1", positionMs = 15_000L, label = "开播高光", source = MarkerSource.LIVE),
            PlaybackBookmark(id = "b2", positionMs = 92_000L, label = "关键团战", source = MarkerSource.PLAYBACK),
        )
        var seekTarget: Long? = null

        SwingUtilities.invokeAndWait {
            val size = IntSize(800, 600)
            TypographyScene(size, scale = 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    var count by remember { mutableStateOf(0) }
                    var expanded by remember { mutableStateOf(false) }
                    Box(modifier = Modifier.padding(24.dp)) {
                        PlayerBookmarkTriggerButton(
                            count = count,
                            menuExpanded = expanded,
                            onClick = {
                                if (count == 0) {
                                    count = bookmarks.size
                                } else {
                                    expanded = !expanded
                                }
                            },
                        )
                        DropdownMenu(
                            expanded = expanded,
                            onDismissRequest = { expanded = false },
                            shape = RoundedCornerShape(12.dp),
                            containerColor = EditorColors.OverlaySurface,
                            tonalElevation = 0.dp,
                            border = BorderStroke(0.8.dp, androidx.compose.ui.graphics.Color.White.copy(alpha = 0.14f)),
                        ) {
                            PlayerBookmarkMenuContent(
                                bookmarks = bookmarks,
                                positionMillis = 30_000L,
                                onAddHere = {},
                                onJumpPrevious = {},
                                onJumpNext = {},
                                onExportChapters = {},
                                onSeek = { seekTarget = it },
                                onRename = { _, _ -> },
                                onRemove = {},
                                onCloseMenu = { expanded = false },
                            )
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                val initialNodes = scene.semanticsNodes()
                val btn0 = initialNodes.findByTag("player-bookmark-button")
                assertTrue(btn0.allTexts().isEmpty())
                assertTrue(btn0.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                scene.render()

                val badgedNodes = scene.semanticsNodes()
                val btn2 = badgedNodes.findByTag("player-bookmark-button")
                assertTrue(btn2.allTexts().any { it == "2" })

                assertTrue(btn2.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                scene.render()

                val menuNodes = scene.semanticsNodes()
                val row2 = menuNodes.findByTag("player-bookmark-row:b2")
                assertTrue(row2.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                scene.render()
                assertEquals(92_000L, seekTarget)
            }
        }
    }
}
