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
        val roomDir = RecordingStorage.roomDir(PlatformId.BILIBILI, "21452505", rootDir)

        assertEquals("bilibili_21452505", roomDir.name)
        assertEquals(rootDir.absolutePath, roomDir.parentFile.absolutePath)

        val sessionDir = RecordingStorage.newSessionDir(PlatformId.BILIBILI, "21452505", rootDir)
        assertTrue(sessionDir.exists())
        assertTrue(sessionDir.isDirectory)
        assertEquals(roomDir.absolutePath, sessionDir.parentFile.absolutePath)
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
}
