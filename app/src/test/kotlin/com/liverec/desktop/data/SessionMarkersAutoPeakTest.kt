package com.liverec.desktop.data

import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.player.PlaybackBookmark
import com.liverec.desktop.player.addBookmark
import com.liverec.desktop.player.nextBookmarkLabel
import com.liverec.desktop.player.renameBookmark
import com.liverec.desktop.recorder.RecordingStorage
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
import java.util.TimeZone

class SessionMarkersAutoPeakTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `AUTO_PEAK source roundtrips across read write and strict mutations while unknown falls back to LIVE`() {
        val sessionDir = tempFolder.newFolder("markers_auto_peak")

        assertEquals(MarkerSource.AUTO_PEAK, MarkerSource.fromKey("auto_peak"))
        assertEquals(MarkerSource.AUTO_PEAK, MarkerSource.fromKey(" AUTO_PEAK "))
        assertEquals(MarkerSource.LIVE, MarkerSource.fromKey("future"))

        val initial = listOf(
            SessionMarker(id = "p1", positionMillis = 12_000L, label = "高能峰值 4.5×", createdAtMillis = 100L, source = MarkerSource.AUTO_PEAK),
            SessionMarker(id = "l1", positionMillis = 25_000L, label = "直播打点", createdAtMillis = 200L, source = MarkerSource.LIVE),
            SessionMarker(id = "b1", positionMillis = 40_000L, label = "播放书签", createdAtMillis = 300L, source = MarkerSource.PLAYBACK),
        )
        SessionMarkerStore.write(sessionDir, initial)

        val rawJson = JSONObject(SessionMarkerStore.fileIn(sessionDir).readText(Charsets.UTF_8))
        assertEquals(1, rawJson.getInt("version"))
        assertEquals("auto_peak", rawJson.getJSONArray("markers").getJSONObject(0).getString("source"))

        val loaded = SessionMarkerStore.read(sessionDir)
        assertEquals(3, loaded.size)
        assertEquals(MarkerSource.AUTO_PEAK, loaded[0].source)
        assertFalse(loaded[0].isManualUserMarker)
        assertTrue(loaded[1].isManualUserMarker)
        assertTrue(loaded[2].isManualUserMarker)

        // 严格写校验必须识别 auto_peak，允许后续新增/删除
        val added = SessionMarkerStore.add(sessionDir, positionMillis = 55_000L, label = "补打点", source = MarkerSource.PLAYBACK)
        assertTrue(added.added)
        assertEquals(4, SessionMarkerStore.read(sessionDir).size)
    }

    @Test
    fun `renaming AUTO_PEAK with changed non-blank label upgrades source to PLAYBACK`() {
        val sessionDir = tempFolder.newFolder("markers_rename_upgrade")
        SessionMarkerStore.write(
            sessionDir,
            listOf(
                SessionMarker(id = "peak-1", positionMillis = 15_000L, label = "高能峰值 3.8×", source = MarkerSource.AUTO_PEAK),
                SessionMarker(id = "live-1", positionMillis = 30_000L, label = "原直播点", source = MarkerSource.LIVE),
            ),
        )

        // 空白重命名无效，不改变 source
        val blank = SessionMarkerStore.rename(sessionDir, "peak-1", "   ")
        assertNull(blank.target)
        assertEquals(MarkerSource.AUTO_PEAK, SessionMarkerStore.read(sessionDir).first { it.id == "peak-1" }.source)

        // 同名提交未发生变化，保持 AUTO_PEAK
        val revision = SessionMarkerStore.revision.value
        val unchanged = SessionMarkerStore.rename(sessionDir, "peak-1", " 高能峰值 3.8× ")
        assertEquals(revision, SessionMarkerStore.revision.value)
        assertNotNull(unchanged.target)
        assertEquals(MarkerSource.AUTO_PEAK, unchanged.target?.source)
        assertFalse(unchanged.target!!.isManualUserMarker)

        // 非空且变化的新名称将 AUTO_PEAK 升级为 PLAYBACK（获得手动书签保护）
        val upgraded = SessionMarkerStore.rename(sessionDir, "peak-1", "翻盘五杀")
        assertNotNull(upgraded.target)
        assertEquals("翻盘五杀", upgraded.target?.label)
        assertEquals(MarkerSource.PLAYBACK, upgraded.target?.source)
        assertTrue(upgraded.target!!.isManualUserMarker)

        val persisted = SessionMarkerStore.read(sessionDir).first { it.id == "peak-1" }
        assertEquals("翻盘五杀", persisted.label)
        assertEquals(MarkerSource.PLAYBACK, persisted.source)
        assertTrue(persisted.isManualUserMarker)

        // 重命名 LIVE 书签时保持原 LIVE 来源不变
        val liveRenamed = SessionMarkerStore.rename(sessionDir, "live-1", "改名直播点")
        assertEquals(MarkerSource.LIVE, liveRenamed.target?.source)
    }

    @Test
    fun `nextDefaultLabel ignores AUTO_PEAK markers so first manual marker starts at number 1`() {
        val sessionDir = tempFolder.newFolder("markers_default_numbering")
        SessionMarkerStore.write(
            sessionDir,
            listOf(
                SessionMarker(id = "a1", positionMillis = 5_000L, label = "高能峰值 4.1×", source = MarkerSource.AUTO_PEAK),
                SessionMarker(id = "a2", positionMillis = 12_000L, label = "标记 #5", source = MarkerSource.AUTO_PEAK),
            ),
        )

        val firstManual = SessionMarkerStore.add(sessionDir, positionMillis = 20_000L, source = MarkerSource.PLAYBACK)
        assertEquals("标记 #1", firstManual.marker.label)
        assertEquals(MarkerSource.PLAYBACK, firstManual.marker.source)

        val secondManual = SessionMarkerStore.add(sessionDir, positionMillis = 35_000L, source = MarkerSource.LIVE)
        assertEquals("标记 #2", secondManual.marker.label)
    }

    @Test
    fun `stored manual bookmark debounces against manual markers only`() {
        val sessionDir = tempFolder.newFolder("markers_manual_at_peak")
        SessionMarkerStore.write(
            sessionDir,
            listOf(SessionMarker(positionMillis = 5_000L, label = "高能峰值", source = MarkerSource.AUTO_PEAK)),
        )

        val added = SessionMarkerStore.add(sessionDir, 5_000L, source = MarkerSource.PLAYBACK, minIntervalMs = 1_000L)
        assertTrue(added.added)
        assertEquals("标记 #1", added.marker.label)
        assertEquals(2, added.markers.size)

        val duplicate = SessionMarkerStore.add(sessionDir, 5_999L, source = MarkerSource.PLAYBACK, minIntervalMs = 1_000L)
        assertFalse(duplicate.added)
        assertEquals(added.marker, duplicate.marker)
        assertTrue(SessionMarkerStore.add(sessionDir, 6_000L, source = MarkerSource.PLAYBACK, minIntervalMs = 1_000L).added)
    }

    @Test
    fun `playback bookmarks ignore automatic peaks for debounce and numbering`() {
        val peaks = listOf(PlaybackBookmark(positionMs = 5_000L, label = "标记 #42", source = MarkerSource.AUTO_PEAK))
        val added = addBookmark(peaks, 5_000L, nextBookmarkLabel(peaks))
        assertEquals(2, added.size)
        assertEquals("标记 #1", added.single { it.source == MarkerSource.PLAYBACK }.label)
        assertSame(added, addBookmark(added, 5_999L))
        assertEquals(3, addBookmark(added, 6_000L).size)
    }

    @Test
    fun `playback renaming a peak upgrades its source only for a different nonblank label`() {
        val peak = PlaybackBookmark(positionMs = 5_000L, label = "高能峰值", source = MarkerSource.AUTO_PEAK)
        val original = listOf(peak)
        assertSame(original, renameBookmark(original, peak.id, "  "))
        assertSame(original, renameBookmark(original, peak.id, " 高能峰值 "))
        assertEquals(
            peak.copy(label = "绝杀", source = MarkerSource.PLAYBACK),
            renameBookmark(original, peak.id, " 绝杀 ").single(),
        )
    }

    @Test
    fun `importReplaySession atomically writes initialMarkers and persists replay highlight metadata`() {
        val recordingsRoot = tempFolder.newFolder("replay_markers_recordings")
        val workRoot = tempFolder.newFolder("replay_markers_work")
        val sourceMp4 = File(workRoot, "replay.mp4").apply { writeBytes(byteArrayOf(0, 0, 0, 24, 102, 116, 121, 112)) }
        val meta = SessionMeta(
            platform = PlatformId.BILIBILI,
            roomId = "21452505",
            startedAtMillis = 1_700_000_000_000L,
            anchorName = "高能主播",
            automatic = true,
            videoDurationMillis = 48_000L,
            replayTrigger = SessionMeta.REPLAY_TRIGGER_SURGE,
            replayPeakRatio = 5.4,
            replayPeakBurstCount = 32,
            replayHighlightScore = 8.75,
        )
        val peakMarkers = listOf(
            SessionMarker(id = "peak-a", positionMillis = 18_000L, label = "高能峰值 5.4×", createdAtMillis = 1_700_000_018_000L, source = MarkerSource.AUTO_PEAK),
            SessionMarker(id = "peak-b", positionMillis = 32_000L, label = "二次爆发 3.9×", createdAtMillis = 1_700_000_032_000L, source = MarkerSource.AUTO_PEAK),
        )

        val storageRevBefore = RecordingStorage.revision.value
        val markerRevBefore = SessionMarkerStore.revision.value

        val imported = RecordingStorage.importReplaySession(
            mp4Source = sourceMp4,
            meta = meta,
            rootDir = recordingsRoot,
            zone = TimeZone.getTimeZone("UTC"),
            initialMarkers = peakMarkers,
        )

        assertNotNull(imported)
        val dir = checkNotNull(imported)
        assertTrue(RecordingStorage.revision.value > storageRevBefore)
        assertTrue(SessionMarkerStore.revision.value > markerRevBefore)

        val persistedMarkers = SessionMarkerStore.read(dir)
        assertEquals(2, persistedMarkers.size)
        assertEquals(listOf("peak-a", "peak-b"), persistedMarkers.map { it.id })
        assertTrue(persistedMarkers.all { it.source == MarkerSource.AUTO_PEAK && !it.isManualUserMarker })

        val archivedMeta = checkNotNull(SessionMetaStore.read(dir))
        assertTrue(archivedMeta.instantReplay)
        assertTrue(archivedMeta.automatic)
        assertEquals(SessionMeta.REPLAY_TRIGGER_SURGE, archivedMeta.replayTrigger)
        assertEquals(5.4, checkNotNull(archivedMeta.replayPeakRatio), 1e-9)
        assertEquals(32, archivedMeta.replayPeakBurstCount)
        assertEquals(8.75, checkNotNull(archivedMeta.replayHighlightScore), 1e-9)

        // 非有限浮点数不写入 JSON，旧 session.json 缺省读为 null
        val nonFiniteDir = tempFolder.newFolder("meta_non_finite")
        SessionMetaStore.writeOrThrow(
            nonFiniteDir,
            meta.copy(
                replayTrigger = "   ",
                replayPeakRatio = Double.NaN,
                replayPeakBurstCount = null,
                replayHighlightScore = Double.POSITIVE_INFINITY,
            ),
        )
        val rawMeta = JSONObject(SessionMetaStore.fileIn(nonFiniteDir).readText())
        assertFalse(rawMeta.has("replayTrigger"))
        assertFalse(rawMeta.has("replayPeakRatio"))
        assertFalse(rawMeta.has("replayPeakBurstCount"))
        assertFalse(rawMeta.has("replayHighlightScore"))
        val readNonFinite = checkNotNull(SessionMetaStore.read(nonFiniteDir))
        assertNull(readNonFinite.replayTrigger)
        assertNull(readNonFinite.replayPeakRatio)
        assertNull(readNonFinite.replayPeakBurstCount)
        assertNull(readNonFinite.replayHighlightScore)
    }

    @Test
    fun `recoverOrphans removes stale incomplete replay shell containing markers json without leaving orphan dir`() {
        val rootDir = tempFolder.newFolder("incomplete_replay_with_markers")
        val staleShell = File(rootDir, "测试主播/20261206_120000").apply { mkdirs() }
        val shellWithUserNote = File(rootDir, "测试主播/20261206_120001").apply { mkdirs() }
        val meta = SessionMeta(
            platform = PlatformId.BILIBILI,
            roomId = "42",
            startedAtMillis = 1_700_000_000_000L,
            instantReplay = true,
        )
        listOf(staleShell, shellWithUserNote).forEach { dir ->
            SessionMetaStore.writeOrThrow(dir, meta)
            SessionMarkerStore.write(
                dir,
                listOf(SessionMarker(id = "p1", positionMillis = 5_000L, label = "高能峰值", source = MarkerSource.AUTO_PEAK)),
            )
            File(dir, RecordingStorage.DANMAKU_JSONL_NAME).writeText("{\"t\":0}\n")
        }
        val staleTmp = File(staleShell, "${RecordingStorage.MP4_NAME}.tmp").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val notedTmp = File(shellWithUserNote, "${RecordingStorage.MP4_NAME}.tmp").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        val userNote = File(shellWithUserNote, "notes.txt").apply { writeText("keep me") }

        val cutoff = 60_000L
        val oldTs = System.currentTimeMillis() - cutoff * 2
        assertTrue(staleTmp.setLastModified(oldTs))
        assertTrue(notedTmp.setLastModified(oldTs))

        val cleaned = RecordingStorage.recoverOrphans(
            rootDir = rootDir,
            minAgeMillis = cutoff,
            migrateLegacy = false,
        )

        assertEquals(2, cleaned)
        assertFalse("含 markers.json 的崩溃残留回放空壳目录必须彻底清理", staleShell.exists())
        assertFalse(notedTmp.exists())
        assertTrue("包含用户额外文件的目录应保留不误删", shellWithUserNote.isDirectory)
        assertTrue(userNote.isFile)
    }
}
