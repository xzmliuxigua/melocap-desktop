package com.liverec.desktop.recorder

import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.platform.PlatformId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel

/**
 * Windows 下目录里有文件句柄开着时，**整个目录改不了名**（WinError 5）。
 *
 * 启动时 `RoomDirectory.seedFrom(RecordingStorage.sessions())` 会把所有 session.json
 * 读一遍，而迁移如果跑在它后面就会永远失败 —— 而失败是**静默**的，
 * 用户只会发现“迁移功能没生效”。
 */
class MigrationRaceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun makeLegacyDir(root: File): File {
        val legacy = File(root, "bilibili_23197314").apply { mkdirs() }
        repeat(3) { i ->
            val s = File(legacy, "2026102${i}_100000").apply { mkdirs() }
            File(s, "seg_000.flv").writeBytes(ByteArray(1024))
            SessionMetaStore.write(
                s,
                SessionMeta(
                    platform = PlatformId.BILIBILI,
                    roomId = "23197314",
                    startedAtMillis = 1792560925033L + i * 1000L,
                    anchorName = "飞天狙想要努力变胖",
                ),
            )
        }
        return legacy
    }

    @Test
    fun `目标目录已存在时应合并而不是放弃`() {
        // 真实场景：新版开始录制后先建了主播名目录，
        // 而旧的 `bilibili_xxx` 里还有 55 场历史录播。
        // 这时改名必然失败，但不能就此放弃 —— 要把旧场次并进去。
        val root = tempFolder.newFolder("merge")
        val legacy = makeLegacyDir(root)
        val existing = File(root, "飞天狙想要努力变胖").apply { mkdirs() }
        val newSession = File(existing, "20261029_205755").apply { mkdirs() }
        File(newSession, "seg_000.flv").writeBytes(ByteArray(2048))
        SessionMetaStore.write(
            newSession,
            SessionMeta(
                platform = PlatformId.BILIBILI,
                roomId = "23197314",
                startedAtMillis = 1793278675759L,
                anchorName = "飞天狙想要努力变胖",
            ),
        )

        val migrated = RecordingStorage.migrateLegacyRoomDirs(root)

        assertEquals("应报告 1 个目录被合并", 1, migrated)
        assertEquals("合并后应有 4 场", 4, existing.listFiles { f -> f.isDirectory }?.size)
        assertFalse("旧目录应被清空后删除", legacy.exists())
    }

    @Test
    fun `合并时遇到同名场次不能覆盖`() {
        // 两边都有 `20261020_100000` 时，必须保留两份数据，
        // 而不是用后来的把先前的覆盖掉。
        val root = tempFolder.newFolder("collision")
        val legacy = makeLegacyDir(root)
        val existing = File(root, "飞天狙想要努力变胖").apply { mkdirs() }
        // 制造同名场次，且内容不同
        val dup = File(existing, "20261020_100000").apply { mkdirs() }
        File(dup, "seg_000.flv").writeBytes(ByteArray(999))

        val migrated = RecordingStorage.migrateLegacyRoomDirs(root)

        assertEquals("1", 1, migrated)
        val names = existing.listFiles { f -> f.isDirectory }!!.map { it.name }.sorted()
        assertTrue("两份数据都必须在：$names", names.size >= 4)
        assertTrue("旧目录应消失", !legacy.exists())
    }

    @Test
    fun `目录里有文件被读时迁移会失败但不崩`() {
        assumeTrue(
            "这个竞态是 Windows 独有的行为",
            System.getProperty("os.name").lowercase().contains("win"),
        )
        val root = tempFolder.newFolder("race")
        val legacy = makeLegacyDir(root)

        // 模拟 `sessions()` 正在读 session.json：持有一个不共享 delete 的读句柄
        val metaFile = File(legacy, "20261020_100000/session.json")
        RandomAccessFile(metaFile, "r").use { raf ->
            val channel: FileChannel = raf.channel
            val locked = channel.tryLock(0L, Long.MAX_VALUE, true)
            try {
                val migrated = RecordingStorage.migrateLegacyRoomDirs(root)

                // 这一次读取挡住了改名，所以迁移数是 0
                assertEquals("文件被占用时应迁移 0 个", 0, migrated)
                // 但必须**原封不动**，不能把数据搞坏
                assertTrue("旧目录必须还在", legacy.isDirectory)
                assertEquals("3 场必须一个不少", 3, legacy.listFiles { f -> f.isDirectory }?.size)
            } finally {
                locked?.release()
            }
        }

        // 句柄关掉之后，迁移必须能成功
        val migratedAfter = RecordingStorage.migrateLegacyRoomDirs(root)
        assertEquals("句柄释放后应迁移成功", 1, migratedAfter)
        assertFalse("旧目录应消失", legacy.exists())
        assertTrue(
            "新目录应存在",
            File(root, "飞天狙想要努力变胖").isDirectory,
        )
    }
}
