package com.liverec.desktop.data

import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.postprocess.MediaTimelineMap
import com.liverec.desktop.postprocess.MediaTimelineSpan
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.recorder.SegmentSpan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class SessionMarkersTest {

    private fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("session-markers-test").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `missing file returns empty and add persists utf8 json atomically`() = withTempDir { dir ->
        assertTrue(SessionMarkerStore.read(dir).isEmpty())

        val beforeRev = SessionMarkerStore.revision.value
        val first = SessionMarkerStore.add(dir, positionMillis = 12_340L, source = MarkerSource.LIVE)
        assertTrue(first.added)
        assertEquals("标记 #1", first.marker.label)
        assertEquals(12_340L, first.marker.positionMillis)
        assertEquals(MarkerSource.LIVE, first.marker.source)
        assertTrue(SessionMarkerStore.revision.value > beforeRev)

        val second = SessionMarkerStore.add(
            dir,
            positionMillis = 45_000L,
            label = "五杀高能",
            source = MarkerSource.LIVE,
        )
        assertTrue(second.added)
        assertEquals("五杀高能", second.marker.label)

        val stored = SessionMarkerStore.read(dir)
        assertEquals(2, stored.size)
        assertEquals(listOf(12_340L, 45_000L), stored.map { it.positionMillis })
        assertEquals(listOf("标记 #1", "五杀高能"), stored.map { it.label })

        // 不应残留任何临时或 .part 文件
        val names = dir.listFiles()?.map { it.name }.orEmpty()
        assertEquals(listOf(SessionMarkerStore.FILE_NAME), names)
    }

    @Test
    fun `default labels increment past highest existing number and sort chronologically`() = withTempDir { dir ->
        val m1 = SessionMarkerStore.add(dir, positionMillis = 30_000L).marker
        val m2 = SessionMarkerStore.add(dir, positionMillis = 10_000L).marker
        val m3 = SessionMarkerStore.add(dir, positionMillis = 20_000L).marker

        assertEquals("标记 #1", m1.label)
        assertEquals("标记 #2", m2.label)
        assertEquals("标记 #3", m3.label)

        val ordered = SessionMarkerStore.read(dir)
        assertEquals(listOf(10_000L, 20_000L, 30_000L), ordered.map { it.positionMillis })

        SessionMarkerStore.remove(dir, m1.id)
        val m4 = SessionMarkerStore.add(dir, positionMillis = 25_000L).marker
        assertEquals("标记 #4", m4.label)
    }

    @Test
    fun `rename updates existing marker and deleting last marker removes json file`() = withTempDir { dir ->
        val added = SessionMarkerStore.add(dir, positionMillis = 8_000L, label = "开局").marker

        val blankResult = SessionMarkerStore.rename(dir, added.id, "   ")
        assertNull(blankResult.target)
        assertEquals("开局", SessionMarkerStore.read(dir).single().label)

        val renamed = SessionMarkerStore.rename(dir, added.id, "关键团战")
        assertNotNull(renamed.target)
        assertEquals("关键团战", renamed.target?.label)
        assertEquals("关键团战", SessionMarkerStore.read(dir).single().label)

        val removed = SessionMarkerStore.remove(dir, added.id)
        assertNotNull(removed.target)
        assertTrue(removed.markers.isEmpty())
        assertFalse(SessionMarkerStore.fileIn(dir).exists())
        assertTrue(SessionMarkerStore.read(dir).isEmpty())
    }

    @Test
    fun `corrupt json and malformed records degrade safely without crashing`() = withTempDir { dir ->
        val file = SessionMarkerStore.fileIn(dir)
        file.writeText("{not valid json", Charsets.UTF_8)
        assertTrue(SessionMarkerStore.read(dir).isEmpty())

        file.writeText(
            """
            {
              "version": 1,
              "markers": [
                "bad-entry",
                {"id": "missing-pos"},
                {"id": "neg-pos", "positionMillis": -50, "label": "负数忽略"},
                {"id": "ok-1", "positionMillis": 0, "label": " ", "source": "playback", "createdAtMillis": 100},
                {"id": "ok-2", "positionMillis": 9000, "label": "反杀", "source": "future", "createdAtMillis": 200}
              ]
            }
            """.trimIndent(),
            Charsets.UTF_8,
        )
        val parsed = SessionMarkerStore.read(dir)
        assertEquals(2, parsed.size)
        assertEquals(0L, parsed[0].positionMillis)
        assertEquals("00:00", parsed[0].label)
        assertEquals(MarkerSource.PLAYBACK, parsed[0].source)
        assertEquals("反杀", parsed[1].label)
        assertEquals(MarkerSource.LIVE, parsed[1].source)
    }

    @Test
    fun `malformed json rejects every mutation and preserves original bytes and revision`() = withTempDir { dir ->
        val file = SessionMarkerStore.fileIn(dir)
        val original = "{\"version\":1,\"markers\":[".toByteArray(Charsets.UTF_8)
        file.writeBytes(original)
        val revision = SessionMarkerStore.revision.value
        val marker = SessionMarker(id = "m1", positionMillis = 1_000L, label = "新标签")

        assertTrue(SessionMarkerStore.read(dir).isEmpty())
        assertThrows(IOException::class.java) { SessionMarkerStore.add(dir, 1_000L) }
        assertThrows(IOException::class.java) { SessionMarkerStore.upsert(dir, marker) }
        assertThrows(IOException::class.java) { SessionMarkerStore.rename(dir, marker.id, "新标题") }
        assertThrows(IOException::class.java) { SessionMarkerStore.remove(dir, marker.id) }
        assertThrows(IOException::class.java) { SessionMarkerStore.write(dir, emptyList()) }
        assertArrayEquals(original, file.readBytes())
        assertEquals(revision, SessionMarkerStore.revision.value)
    }

    @Test
    fun `empty invalid utf8 wrong shape and malformed entries are not empty for mutations`() = withTempDir { dir ->
        val file = SessionMarkerStore.fileIn(dir)
        val damaged = listOf(
            byteArrayOf(),
            "{}".toByteArray(),
            "{version:1,markers:[]}".toByteArray(),
            "{\"version\":1,\"markers\":[{\"id\":\"m1\",\"positionMillis\":0},]}".toByteArray(),
            "{\"version\":9,\"markers\":[]}".toByteArray(),
            "{\"version\":1,\"markers\":[{\"id\":\"ok\",\"positionMillis\":5},{\"id\":\"missing-pos\"}]}".toByteArray(),
            "{\"version\":1,\"markers\":[{\"id\":\"bad-time\",\"positionMillis\":4.5}]}".toByteArray(),
            "{\"version\":1,\"markers\":[{\"id\":\"same\",\"positionMillis\":5},{\"id\":\"same\",\"positionMillis\":6}]}".toByteArray(),
            "{\"version\":1,\"markers\":[]} unexpected suffix".toByteArray(),
            "{\"version\":1,\"markers\":[{\"id\":\"m1\",\"positionMillis\":0,\"label\":\"".toByteArray() +
                byteArrayOf(0xC3.toByte(), 0x28) + "\"}]}".toByteArray(),
        )
        for (original in damaged) {
            file.writeBytes(original)
            assertThrows(IOException::class.java) { SessionMarkerStore.add(dir, 1_000L) }
            assertArrayEquals(original, file.readBytes())
        }
    }

    @Test
    fun `missing session rejects writes and is never recreated`() = withTempDir { root ->
        val dir = File(root, "unavailable-session")
        val revision = SessionMarkerStore.revision.value

        assertThrows(IOException::class.java) { SessionMarkerStore.add(dir, 1_000L) }
        assertFalse(dir.exists())
        assertEquals(revision, SessionMarkerStore.revision.value)
    }

    @Test
    fun `unreadable marker path does not suppress a failed write or change revision`() = withTempDir { dir ->
        val markerPath = SessionMarkerStore.fileIn(dir).apply { mkdir() }
        val untouched = File(markerPath, "keep").apply { writeText("原内容") }
        val revision = SessionMarkerStore.revision.value

        assertTrue(SessionMarkerStore.read(dir).isEmpty())
        assertThrows(IOException::class.java) { SessionMarkerStore.add(dir, 1_000L) }
        assertTrue(markerPath.isDirectory)
        assertEquals("原内容", untouched.readText())
        assertEquals(revision, SessionMarkerStore.revision.value)
        assertEquals(listOf(SessionMarkerStore.FILE_NAME), dir.listFiles()?.map { it.name })
    }

    @Test
    fun `failed utf8 encoding leaves existing marker file and revision unchanged`() = withTempDir { dir ->
        val original = SessionMarkerStore.add(dir, positionMillis = 1_000L, label = "原标签").marker
        val file = SessionMarkerStore.fileIn(dir)
        val bytes = file.readBytes()
        val revision = SessionMarkerStore.revision.value

        assertThrows(IOException::class.java) { SessionMarkerStore.rename(dir, original.id, "\uD800") }
        assertArrayEquals(bytes, file.readBytes())
        assertEquals(revision, SessionMarkerStore.revision.value)
        assertEquals(listOf(SessionMarkerStore.FILE_NAME), dir.listFiles()?.map { it.name })
    }

    @Test
    fun `enqueue serializes concurrent writes and flush waits for completion`() = withTempDir { dir ->
        for (i in 1..5) {
            val pos = i * 5_000L
            SessionMarkerStore.enqueue(dir) {
                SessionMarkerStore.add(dir, positionMillis = pos, label = "并发 #$i", source = MarkerSource.PLAYBACK)
            }
        }
        runBlocking {
            SessionMarkerStore.flush(dir)
        }
        val stored = SessionMarkerStore.read(dir)
        assertEquals(5, stored.size)
        assertEquals((1..5).map { "并发 #$it" }, stored.map { it.label })
    }

    @Test
    fun `submit isolates sessions and returns fifo success failure and cancellation`() = withTempDir { root ->
        val dir = File(root, "first").apply { mkdir() }
        val other = File(root, "independent").apply { mkdir() }
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val effects = CopyOnWriteArrayList<String>()
        val bad = IOException("test write failure")
        runBlocking {
            val first = SessionMarkerStore.submit(dir) {
                started.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                effects += "first"
                1
            }
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS))
                val fails = SessionMarkerStore.submit(dir) { effects += "fails"; throw bad }
                val cancels = SessionMarkerStore.submit(dir) { effects += "cancels"; throw CancellationException("test") }
                val last = SessionMarkerStore.submit(dir) { effects += "last"; 4 }

                val otherResult = SessionMarkerStore.submit(other) { "independent" }
                assertEquals("independent", kotlinx.coroutines.withTimeout(3_000L) { otherResult.await() })
                assertTrue(effects.isEmpty())
                release.countDown()
                SessionMarkerStore.flush(dir)

                assertEquals(listOf("first", "fails", "cancels", "last"), effects.toList())
                assertEquals(1, first.await())
                val writeFailure = runCatching { fails.await() }.exceptionOrNull()
                assertTrue(writeFailure is IOException)
                assertEquals(bad.message, writeFailure?.message)
                assertTrue(runCatching { cancels.await() }.exceptionOrNull() is CancellationException)
                assertEquals(4, last.await())
            } finally {
                release.countDown()
                SessionMarkerStore.flush(dir)
            }
        }
    }

    @Test
    fun `valid legacy array can be mutated without changing existing marker identity`() = withTempDir { dir ->
        SessionMarkerStore.fileIn(dir).writeText("""[{"id":"old","positionMillis":5,"label":"旧标签"}]""")
        val existing = SessionMarkerStore.read(dir).single()
        val added = SessionMarkerStore.add(dir, 1_000L, label = "新标签")
        assertEquals(listOf(existing, added.marker), SessionMarkerStore.read(dir))
    }

    @Test
    fun `recording storage ignores markers json in summarize segments clips and sessions`() = withTempDir { root ->
        val roomDir = File(root, "bilibili_1001").apply { mkdirs() }
        val sessionDir = File(roomDir, "20261130_120000").apply { mkdirs() }
        val flv = File(sessionDir, "seg_000.flv").apply { writeBytes(byteArrayOf(0x46, 0x4C, 0x56, 1)) }
        SessionMetaStore.write(
            sessionDir,
            SessionMeta(
                platform = PlatformId.BILIBILI,
                roomId = "1001",
                startedAtMillis = 1_700_000_000_000L,
                displayName = "测试主播",
                segments = listOf(SegmentSpan(name = flv.name, startMillis = 0L, durationMillis = 60_000L)),
            ),
        )
        SessionMarkerStore.add(sessionDir, positionMillis = 15_000L, label = "保留打点")

        val summary = RecordingStorage.summarize(sessionDir, platformKey = "bilibili", roomId = "1001")
        assertNotNull(summary)
        assertFalse(summary!!.incomplete)
        assertEquals(1, summary.segmentCount)
        assertEquals(listOf(flv), RecordingStorage.segments(sessionDir))
        assertTrue(RecordingStorage.clipsIn(sessionDir).isEmpty())
        assertEquals(listOf(sessionDir), RecordingStorage.sessions(root).map { it.dir })
        assertTrue(SessionMarkerStore.fileIn(sessionDir).isFile)
        assertEquals(1, SessionMarkerStore.read(sessionDir).size)

        // 只有 markers.json 而无音视频的目录不会被当成录播场次
        val emptyMarkerOnlyDir = File(roomDir, "20261130_130000").apply { mkdirs() }
        SessionMarkerStore.add(emptyMarkerOnlyDir, positionMillis = 5_000L, label = "孤立标签")
        assertNull(RecordingStorage.summarize(emptyMarkerOnlyDir, platformKey = "bilibili", roomId = "1001"))
    }

    @Test
    fun `timeline mapping aligns markers across deleted segments and supports round trip`() {
        // 第 1 段 0..60s，第 2 段 60..120s 已删除，第 3 段 120..180s 拼接后在 60..120s
        val timeline = MediaTimelineMap(
            spans = listOf(
                MediaTimelineSpan(
                    name = "seg_000.flv",
                    sourceStartMillis = 0L,
                    sourceEndMillis = 60_000L,
                    mediaStartMillis = 0L,
                    mediaEndMillis = 60_000L,
                ),
                MediaTimelineSpan(
                    name = "seg_002.flv",
                    sourceStartMillis = 120_000L,
                    sourceEndMillis = 180_000L,
                    mediaStartMillis = 60_000L,
                    mediaEndMillis = 120_000L,
                ),
            ),
        )
        assertTrue(timeline.hasGaps)

        val liveInSeg1 = SessionMarker(id = "m1", positionMillis = 30_000L, label = "一段")
        val liveInDeletedSeg2 = SessionMarker(id = "m2", positionMillis = 90_000L, label = "已删段")
        val liveInSeg3 = SessionMarker(id = "m3", positionMillis = 150_000L, label = "三段")

        assertEquals(30_000L, mapMarkerSourceToMediaMillis(30_000L, timeline))
        assertNull(mapMarkerSourceToMediaMillis(90_000L, timeline))
        assertEquals(90_000L, mapMarkerSourceToMediaMillis(150_000L, timeline))

        val mapped = mapMarkersSourceToMedia(listOf(liveInSeg1, liveInDeletedSeg2, liveInSeg3), timeline)
        assertEquals(listOf("m1", "m3"), mapped.map { it.id })
        assertEquals(listOf(30_000L, 90_000L), mapped.map { it.positionMillis })

        // 在媒体 95_000ms 打点，应映射回原始录制时间轴 155_000ms
        assertEquals(155_000L, mapMarkerMediaToSourceMillis(95_000L, timeline))
        // 在媒体 25_000ms 打点，仍在第 1 段 25_000ms
        assertEquals(25_000L, mapMarkerMediaToSourceMillis(25_000L, timeline))
    }
}
