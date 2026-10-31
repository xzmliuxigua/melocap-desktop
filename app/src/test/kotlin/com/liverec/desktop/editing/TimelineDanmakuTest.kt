package com.liverec.desktop.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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
}
