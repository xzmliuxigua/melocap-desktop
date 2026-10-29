package com.liverec.desktop.recorder

import com.liverec.desktop.platform.PlatformId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream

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

        // 2. 创建一个过小的无效残留分段（<= 9 字节）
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
        // 认不出目录名时必须从 session.json 读，否则 55 场录播会从「B站」分类里消失。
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
}
