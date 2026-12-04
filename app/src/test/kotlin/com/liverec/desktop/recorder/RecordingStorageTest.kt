package com.liverec.desktop.recorder

import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.platform.PlatformId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.TimeZone

class RecordingStorageTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun testRoomDirAndSessionDirPlanning() {
        val rootDir = tempFolder.newFolder("recordings_root")
        val roomDir = RecordingStorage.roomDir(PlatformId.BILIBILI, "21452505", rootDir = rootDir)

        assertEquals("bilibili_21452505", roomDir.name)
        assertEquals(rootDir.absolutePath, roomDir.parentFile.absolutePath)

        val sessionDir = RecordingStorage.newSessionDir(PlatformId.BILIBILI, "21452505", rootDir = rootDir)
        assertTrue(sessionDir.exists())
        assertTrue(sessionDir.isDirectory)
        assertEquals(roomDir.absolutePath, sessionDir.parentFile.absolutePath)

        // 指定主播名称时以主播名称命名
        val streamerDir = RecordingStorage.roomDir(
            PlatformId.BILIBILI,
            "21452505",
            streamerName = "飞天狙想要努力变胖",
            rootDir = rootDir,
        )
        assertEquals("飞天狙想要努力变胖", streamerDir.name)

        // 主播名称含有非法文件路径字符时自动清洗
        val dirtyStreamerDir = RecordingStorage.roomDir(
            PlatformId.BILIBILI,
            "21452505",
            streamerName = "飞天狙/努力:变胖?* ",
            rootDir = rootDir,
        )
        assertEquals("飞天狙_努力_变胖", dirtyStreamerDir.name)
    }

    @Test
    fun testRecoverOrphansAtomically() {
        val rootDir = tempFolder.newFolder("recover_root")
        val sessionDir = File(rootDir, "bilibili_123/20261014_100000").apply { mkdirs() }

        // 1. 创建一个合法的崩溃残留分段（大文件且修改时间在 1 分钟前）
        val validPart = File(sessionDir, "seg_000.flv.part")
        FileOutputStream(validPart).use { fos ->
            // 写入大于 FLV Header 长度（9字节）+ 假数据
            fos.write(ByteArray(1024) { 0x55 })
        }
        validPart.setLastModified(System.currentTimeMillis() - 60_000L)

        // 2. 创建一个过小的无效残留（小于 FLV Header）
        val emptyPart = File(sessionDir, "seg_001.flv.part")
        FileOutputStream(emptyPart).use { fos ->
            fos.write(ByteArray(5))
        }
        emptyPart.setLastModified(System.currentTimeMillis() - 60_000L)

        // 3. 执行崩溃抢救逻辑（minAgeMillis = 1000）
        val recoveredCount = RecordingStorage.recoverOrphans(rootDir = rootDir, minAgeMillis = 1000L)
        assertEquals(1, recoveredCount)

        // 4. 校验 validPart 已被重命名为 seg_000.flv 且 .part 不复存在
        val rescuedFlv = File(sessionDir, "seg_000.flv")
        assertTrue("Rescued FLV file must exist", rescuedFlv.exists())
        assertEquals(1024L, rescuedFlv.length())
        assertFalse("Original .part file must no longer exist", validPart.exists())

        // 5. 校验 emptyPart 已被自动删除防垃圾占用
        assertFalse("Empty .part file must be discarded", emptyPart.exists())
    }

    @Test
    fun testClipIndexCalculation() {
        assertEquals(1, RecordingStorage.clipIndexOf("clip_001.mp4"))
        assertEquals(42, RecordingStorage.clipIndexOf("clip_042.mp4"))
        assertEquals(0, RecordingStorage.clipIndexOf("random_video.mp4"))
        assertEquals(0, RecordingStorage.clipIndexOf("clip_abc.mp4"))
    }

    @Test
    fun testSessionsReadsPlatformFromSessionJsonWhenDirIsStreamerName() {
        // 新格式目录名是纯主播名，名字里没有平台和房间号。
        // 认不出时必须从 session.json 读，否则 55 场录播会从「B站」分类里消失。
        val rootDir = tempFolder.newFolder("streamer_named_root")
        val sessionDir = File(rootDir, "飞天狙想要努力变胖/20261029_100000").apply { mkdirs() }
        File(sessionDir, "session.json").writeText(
            """{"platform":"bilibili","roomId":"23197314","startedAtMillis":1793268000000}"""
        )
        File(sessionDir, "seg_000.flv").writeBytes(ByteArray(1024))

        val sessions = RecordingStorage.sessions(rootDir)

        assertEquals(1, sessions.size)
        assertEquals("bilibili", sessions[0].platformKey)
        assertEquals("23197314", sessions[0].roomId)
    }

    @Test
    fun testSessionsKeepsLegacyDirNameAuthoritative() {
        // 目录名能认出来时以目录名为准，不被 session.json 里过时的房间号带跑
        val rootDir = tempFolder.newFolder("legacy_name_root")
        val sessionDir = File(rootDir, "douyu_999/20261029_100000").apply { mkdirs() }
        File(sessionDir, "session.json").writeText(
            """{"platform":"douyu","roomId":"999","startedAtMillis":1793268000000}"""
        )
        File(sessionDir, "seg_000.flv").writeBytes(ByteArray(1024))

        val sessions = RecordingStorage.sessions(rootDir)

        assertEquals(1, sessions.size)
        assertEquals("douyu", sessions[0].platformKey)
        assertEquals("999", sessions[0].roomId)
    }

    @Test
    fun testSessionsToleratesDirWithoutSessionJson() {
        // 认不出平台又没有 session.json：不能崩，也不能把整棵树吞掉
        val rootDir = tempFolder.newFolder("unknown_root")
        val sessionDir = File(rootDir, "Apex Legends/20261029_100000").apply { mkdirs() }
        File(sessionDir, "seg_000.flv").writeBytes(ByteArray(1024))

        val sessions = RecordingStorage.sessions(rootDir)

        assertEquals(1, sessions.size)
        assertEquals("", sessions[0].platformKey)
    }

    @Test
    fun testMigrateLegacyRoomDirs() {
        val rootDir = tempFolder.newFolder("migrate_root")
        val legacyDir = File(rootDir, "bilibili_23197314")
        val sessionDir = File(legacyDir, "20261029_100000").apply { mkdirs() }
        File(sessionDir, "session.json").writeText(
            """{"platform":"bilibili","roomId":"23197314","anchorName":"飞天狙想要努力变胖"}"""
        )

        val migrated = RecordingStorage.migrateLegacyRoomDirs(rootDir)
        assertEquals(1, migrated)
        assertFalse(legacyDir.exists())
        val targetDir = File(rootDir, "飞天狙想要努力变胖")
        assertTrue(targetDir.exists())
        assertTrue(File(targetDir, "20261029_100000/session.json").exists())
    }

    @Test
    fun `instant replay metadata round trips and old json defaults false`() {
        val rootDir = tempFolder.newFolder("meta_root")
        val instantDir = File(rootDir, "instant").apply { mkdirs() }
        val instantMeta = SessionMeta(
            platform = PlatformId.BILIBILI,
            roomId = "42",
            startedAtMillis = 1_700_000_000_000L,
            instantReplay = true,
        )

        SessionMetaStore.write(instantDir, instantMeta)

        assertTrue(JSONObject(File(instantDir, "session.json").readText()).getBoolean("instantReplay"))
        assertEquals(instantMeta, SessionMetaStore.read(instantDir))

        val ordinaryDir = File(rootDir, "ordinary").apply { mkdirs() }
        val ordinaryMeta = instantMeta.copy(instantReplay = false)
        SessionMetaStore.write(ordinaryDir, ordinaryMeta)
        assertFalse(JSONObject(File(ordinaryDir, "session.json").readText()).has("instantReplay"))

        val oldDir = File(rootDir, "old").apply { mkdirs() }
        File(oldDir, "session.json").writeText(
            """{"platform":"bilibili","roomId":"42","startedAtMillis":1700000000000}"""
        )
        assertEquals(false, SessionMetaStore.read(oldDir)?.instantReplay)
    }

    @Test
    fun `writeOrThrow fails when session directory cannot be created`() {
        val rootDir = tempFolder.newFolder("invalid-meta-root")
        val blocker = File(rootDir, "not-a-directory").apply { writeText("file") }
        val meta = SessionMeta(PlatformId.BILIBILI, "42", 1_700_000_000_000L)

        var thrown = false
        try {
            SessionMetaStore.writeOrThrow(File(blocker, "session"), meta)
        } catch (_: Exception) {
            thrown = true
        }

        assertTrue("writeOrThrow must surface metadata write failures", thrown)
    }

    @Test
    fun `recoverOrphans removes stale incomplete cross-volume replay shells only`() {
        val rootDir = tempFolder.newFolder("incomplete-replay-root")
        val staleDir = File(rootDir, "主播/20261204_100000").apply { mkdirs() }
        val freshDir = File(rootDir, "主播/20261204_100001").apply { mkdirs() }
        val completeDir = File(rootDir, "主播/20261204_100002").apply { mkdirs() }
        val meta = SessionMeta(
            platform = PlatformId.BILIBILI,
            roomId = "42",
            startedAtMillis = 1_700_000_000_000L,
            instantReplay = true,
        )
        listOf(staleDir, freshDir, completeDir).forEach { SessionMetaStore.write(it, meta) }

        val stalePart = File(staleDir, "${RecordingStorage.MP4_NAME}.tmp").apply {
            writeBytes(byteArrayOf(1, 2, 3))
        }
        val freshPart = File(freshDir, "${RecordingStorage.MP4_NAME}.tmp").apply {
            writeBytes(byteArrayOf(4, 5, 6))
        }
        val completePart = File(completeDir, "${RecordingStorage.MP4_NAME}.tmp").apply {
            writeBytes(byteArrayOf(7, 8, 9))
        }
        File(staleDir, RecordingStorage.DANMAKU_JSONL_NAME).writeText("{\"t\":0}\n")
        val validMp4 = RecordingStorage.mp4In(completeDir).apply { writeBytes(byteArrayOf(10, 11, 12)) }
        val cutoffAgeMillis = 60_000L
        assertTrue(stalePart.setLastModified(System.currentTimeMillis() - cutoffAgeMillis * 2))
        assertTrue(completePart.setLastModified(System.currentTimeMillis() - cutoffAgeMillis * 2))
        assertTrue(freshPart.setLastModified(System.currentTimeMillis()))

        val cleaned = RecordingStorage.recoverOrphans(
            rootDir = rootDir,
            minAgeMillis = cutoffAgeMillis,
            migrateLegacy = false,
        )

        assertEquals(1, cleaned)
        assertFalse("stale temp video should be removed", stalePart.exists())
        assertFalse("stale empty replay shell and sidecars should be removed", staleDir.exists())
        assertTrue("fresh temp video must be retained", freshPart.isFile)
        assertTrue("fresh replay shell must be retained", freshDir.isDirectory)
        assertTrue("temp video beside a valid final MP4 must be retained", completePart.isFile)
        assertTrue("valid final MP4 must never be deleted", validMp4.isFile)
        assertTrue("completed replay directory must be retained", completeDir.isDirectory)
    }

    @Test
    fun `import replay archives under streamer room and avoids timestamp collisions`() {
        val recordingsRoot = tempFolder.newFolder("replay-recordings")
        val workRoot = tempFolder.newFolder("replay-work")
        val source = File(workRoot, "replay.mp4").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val jsonl = File(workRoot, "danmaku.jsonl").apply { writeText("{\"t\":0}\n") }
        val ass = File(workRoot, "danmaku.ass").apply { writeText("[Script Info]\n") }
        val xml = File(workRoot, "danmaku.xml").apply { writeText("<i/>\n") }
        val meta = SessionMeta(
            platform = PlatformId.BILIBILI,
            roomId = "21452505",
            startedAtMillis = 1_700_000_000_000L,
            anchorName = "测试主播",
            displayName = "直播昵称",
            segmentCount = 8,
            totalBytes = 999L,
            cleanEnd = false,
            videoDurationMillis = 321L,
        )
        val zone = TimeZone.getTimeZone("UTC")
        val initialRevision = RecordingStorage.revision.value
        val existing = File(recordingsRoot, "测试主播/20231114_221320").apply { mkdirs() }
        val protectedVideo = File(existing, "session.mp4").apply { writeBytes(byteArrayOf(9, 8, 7)) }

        val imported = RecordingStorage.importReplaySession(
            mp4Source = source,
            meta = meta,
            danmakuJsonlSource = jsonl,
            danmakuAssSource = ass,
            danmakuXmlSource = xml,
            rootDir = recordingsRoot,
            zone = zone,
        )

        assertEquals(File(recordingsRoot, "测试主播/20231114_221320_2"), imported)
        assertFalse("同名后缀避让成功后应移动源视频", source.exists())
        assertTrue(protectedVideo.isFile)
        assertEquals(byteArrayOf(9, 8, 7).toList(), protectedVideo.readBytes().toList())
        assertEquals(byteArrayOf(1, 2, 3, 4).toList(), File(checkNotNull(imported), "session.mp4").readBytes().toList())
        assertEquals("{\"t\":0}\n", File(checkNotNull(imported), "danmaku.jsonl").readText())
        assertEquals("[Script Info]\n", File(checkNotNull(imported), "danmaku.ass").readText())
        assertEquals("<i/>\n", File(checkNotNull(imported), "danmaku.xml").readText())

        val archivedMeta = checkNotNull(SessionMetaStore.read(checkNotNull(imported)))
        assertEquals(true, archivedMeta.instantReplay)
        assertEquals(true, archivedMeta.cleanEnd)
        assertEquals(0, archivedMeta.segmentCount)
        assertEquals(4L, archivedMeta.totalBytes)
        assertEquals(meta.videoDurationMillis, archivedMeta.videoDurationMillis)
        assertEquals(initialRevision + 1L, RecordingStorage.revision.value)

        val regularDir = RecordingStorage.newSessionDir(
            PlatformId.BILIBILI,
            "21452505",
            streamerName = "测试主播",
            rootDir = recordingsRoot,
        )
        assertEquals("测试主播", regularDir.parentFile.name)
        assertEquals(checkNotNull(imported).parentFile, regularDir.parentFile)
        assertTrue(RecordingStorage.sessions(recordingsRoot).single { it.dir == imported }.isInstantReplay)
        assertEquals(0L, RecordingStorage.sessions(recordingsRoot).single { it.dir == imported }.totalBytes)
    }

    @Test
    fun `import replay rejects missing or empty media without creating recordings`() {
        val recordingsRoot = tempFolder.newFolder("empty-import-root")
        val missing = File(tempFolder.root, "missing.mp4")
        val empty = File(tempFolder.root, "empty.mp4").apply { createNewFile() }
        val meta = SessionMeta(PlatformId.BILIBILI, "42", 1_700_000_000_000L)
        val revision = RecordingStorage.revision.value

        assertNull(RecordingStorage.importReplaySession(missing, meta, rootDir = recordingsRoot))
        assertNull(RecordingStorage.importReplaySession(empty, meta, rootDir = recordingsRoot))
        assertTrue(recordingsRoot.listFiles().orEmpty().isEmpty())
        assertEquals(revision, RecordingStorage.revision.value)
    }
}
