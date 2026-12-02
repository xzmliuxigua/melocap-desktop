package com.liverec.desktop.editing

import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuStore
import com.liverec.desktop.data.SessionMeta
import com.liverec.desktop.data.SessionMetaStore
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.SegmentSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TimelineDanmakuTest {

    private val sessionDir = File("C:/fake/session")

    private fun video(inMs: Long, outMs: Long, ref: String = "room/s1") =
        ClipSegment.Video(source = ClipSource.session(ref), inMillis = inMs, outMillis = outMs)

    @Test
    fun `单段内的弹幕按入点平移`() {
        val segments = listOf(video(10_000L, 20_000L))
        val timestamps = projectDanmakuTimestamps(
            segments = segments,
            sessionDirOf = { sessionDir },
            reader = { listOf(9_999L, 10_000L, 15_000L, 19_999L, 20_000L) },
        )
        // 落在 [10000, 20000) 的三条被平移到 0 基准
        assertEquals(listOf(0L, 5_000L, 9_999L), timestamps)
    }

    @Test
    fun `多段按顺序累加偏移`() {
        val segments = listOf(
            video(0L, 10_000L, ref = "a"),
            video(30_000L, 40_000L, ref = "b"),
        )
        val timestamps = projectDanmakuTimestamps(
            segments = segments,
            sessionDirOf = { sessionDir },
            reader = { listOf(5_000L, 35_000L) },
        )
        // 第一段偏移 0，第二段偏移 = 第一段时长 10000
        assertEquals(listOf(5_000L, 15_000L), timestamps)
    }

    @Test
    fun `裁掉的部分不在密度图上留痕迹`() {
        val segments = listOf(video(20_000L, 30_000L))
        val timestamps = projectDanmakuTimestamps(
            segments = segments,
            sessionDirOf = { sessionDir },
            reader = { listOf(0L, 5_000L, 25_000L) },
        )
        assertEquals(listOf(5_000L), timestamps)
    }

    @Test
    fun `外部导入素材不产生弹幕`() {
        val segments = listOf(
            ClipSegment.Video(source = ClipSource.file("media/x.mp4"), inMillis = 0L, outMillis = 10_000L),
        )
        val timestamps = projectDanmakuTimestamps(
            segments = segments,
            sessionDirOf = { sessionDir },
            reader = { listOf(1_000L) },
        )
        assertTrue(timestamps.isEmpty())
    }

    @Test
    fun `图片段不产生弹幕`() {
        val segments = listOf(
            ClipSegment.Still(source = ClipSource.file("media/p.jpg"), durationMillis = 3_000L),
        )
        val timestamps = projectDanmakuTimestamps(
            segments = segments,
            sessionDirOf = { sessionDir },
            reader = { listOf(1_000L) },
        )
        assertTrue(timestamps.isEmpty())
    }

    @Test
    fun `同一场次只读一次文件`() {
        var reads = 0
        val segments = listOf(
            video(0L, 10_000L, ref = "same"),
            video(10_000L, 20_000L, ref = "same"),
        )
        projectDanmakuTimestamps(
            segments = segments,
            sessionDirOf = { sessionDir },
            reader = { reads++; listOf(5_000L, 15_000L) },
        )
        assertEquals(1, reads)
    }

    @Test
    fun `空项目返回空列表`() {
        assertTrue(projectDanmakuTimestamps(emptyList(), sessionDirOf = { sessionDir }).isEmpty())
    }

    @Test
    fun `倍速与删段空洞精确投影弹幕时间戳`() {
        val seg0 = File("C:/fake/seg_000.flv")
        val seg2 = File("C:/fake/seg_002.flv")
        val fastGap = ClipSegment.Video(
            id = "v-gap",
            source = ClipSource.session("room/s1"),
            range = ClipRange(0L, 30_000L),
            speed = 2.0f,
        )
        val timestamps = projectDanmakuTimestamps(
            segments = listOf(fastGap),
            sessionDirOf = { sessionDir },
            reader = { listOf(2_000L, 15_000L, 24_000L) },
            materialOf = {
                ClipMaterial(
                    listOf(
                        MaterialPart(seg0, 0L, 10_000L),
                        MaterialPart(seg2, 20_000L, 30_000L),
                    ),
                )
            },
        )
        // [0..10s] @2x -> [0..5s]：2000ms -> 1000ms
        // [10..20s] 已删空洞：15000ms 被丢弃
        // [20..30s] @2x -> [5..10s]：24000ms -> 5000 + (4000 / 2) = 7000ms
        assertEquals(listOf(1_000L, 7_000L), timestamps)
    }

    @Test
    fun `exportSyncedDanmakuAss 对齐分段与倍速并写出标准 ASS`() {
        val root = Files.createTempDirectory("danmaku-ass-export").toFile()
        try {
            val session = File(root, "session").apply { mkdirs() }
            val seg0 = File(session, "seg_000.flv").apply { writeText("stub0") }
            val seg2 = File(session, "seg_002.flv").apply { writeText("stub2") }
            SessionMetaStore.write(
                session,
                SessionMeta(
                    platform = PlatformId.BILIBILI,
                    roomId = "1",
                    startedAtMillis = 1_000L,
                    segments = listOf(
                        SegmentSpan("seg_000.flv", 0L, 10_000L),
                        SegmentSpan("seg_001.flv", 10_000L, 10_000L),
                        SegmentSpan("seg_002.flv", 20_000L, 10_000L),
                    ),
                ),
            )
            val store = DanmakuStore.open(session)
            store.append(DanmakuItem(atMillis = 2_000L, text = "开场高能", user = "甲", uid = 1L))
            store.append(DanmakuItem(atMillis = 15_000L, text = "已删段弹幕", user = "乙", uid = 2L))
            store.append(DanmakuItem(atMillis = 24_000L, text = "后段名场面", user = "丙", uid = 3L))
            store.append(
                DanmakuItem(
                    atMillis = 22_000L,
                    text = "醒目留言SC",
                    user = "老板",
                    uid = 4L,
                    kind = DanmakuKind.SUPER_CHAT,
                    price = 50,
                    holdMillis = 6_000L,
                ),
            )
            store.finish()

            val slices = listOf(
                ExportSlice(seg0, inMillis = 0L, outMillis = 10_000L, atMillis = 0L, speed = 2.0f),
                ExportSlice(seg2, inMillis = 0L, outMillis = 10_000L, atMillis = 5_000L, speed = 2.0f),
            )

            val mapped = projectSliceDanmakuItems(slices)
            assertEquals(3, mapped.size)
            assertEquals("开场高能", mapped[0].text)
            assertEquals(1_000L, mapped[0].atMillis)
            assertEquals("醒目留言SC", mapped[1].text)
            assertEquals(6_000L, mapped[1].atMillis)
            assertEquals(3_000L, mapped[1].holdMillis)
            assertEquals("后段名场面", mapped[2].text)
            assertEquals(7_000L, mapped[2].atMillis)

            val outAss = File(root, "synced.ass")
            val written = exportSyncedDanmakuAss(slices, width = 1080, height = 1920, outFile = outAss)
            assertNotNull(written)
            val text = outAss.readText(Charsets.UTF_8)
            assertTrue(text.contains("PlayResX: 1080"))
            assertTrue(text.contains("PlayResY: 1920"))
            assertTrue(text.contains("开场高能"))
            assertTrue(text.contains("后段名场面"))
            assertTrue(text.contains("醒目留言SC"))
            assertTrue(!text.contains("已删段弹幕"))

            // 纯静态图切片无弹幕时返回 null
            val emptyOut = File(root, "empty.ass")
            val stillSlices = listOf(ExportSlice(File(root, "a.png"), 0L, 3_000L, 0L, isStill = true))
            assertNull(exportSyncedDanmakuAss(stillSlices, width = 1280, height = 720, outFile = emptyOut))
        } finally {
            root.deleteRecursively()
        }
    }
}
