package com.liverec.desktop.ui.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class TimelineJianyingFeaturesTest {

    @Test
    fun `rulerSubdivisions 在高倍率缩放下提供亚秒细刻度`() {
        assertEquals(10, TimelineMetrics.rulerSubdivisions(pxPerSecond = 140f, stepSeconds = 1))
        assertEquals(5, TimelineMetrics.rulerSubdivisions(pxPerSecond = 80f, stepSeconds = 1))
        assertEquals(2, TimelineMetrics.rulerSubdivisions(pxPerSecond = 24f, stepSeconds = 1))
        assertEquals(4, TimelineMetrics.rulerSubdivisions(pxPerSecond = 50f, stepSeconds = 2))
        assertEquals(5, TimelineMetrics.rulerSubdivisions(pxPerSecond = 20f, stepSeconds = 5))
    }

    @Test
    fun `formatPreciseTimecode 正确区分小时以内与跨小时格式`() {
        assertEquals("00:00.0", TimelineMetrics.formatPreciseTimecode(0L))
        assertEquals("01:23.5", TimelineMetrics.formatPreciseTimecode(83_460L))
        assertEquals("1:02:03.4", TimelineMetrics.formatPreciseTimecode(3_723_400L))
    }

    @Test
    fun `subtitleSnapTargets 正确赋予定位优先级（接缝与播放头优先于字幕边与弹幕峰值）`() {
        val targets = MagnetSnap.subtitleSnapTargets(
            seamsMillis = listOf(0L, 10_000L),
            playheadMs = 5_000L,
            otherSubtitleEdgesMs = listOf(5_015L, 8_000L),
            danmakuPeaksMs = listOf(5_020L, 15_000L),
        )
        val snapped = MagnetSnap.snapTargetsDetailed(
            edgeMillis = 5_010L,
            targets = targets,
            pxPerSecond = 24f,
        )
        assertTrue(snapped.snapped)
        assertEquals(5_000L, snapped.millis)
    }

    @Test
    fun `subtitleTrackHeightDp 按重叠子轨数稳步扩展且不超过上限`() {
        assertEquals(34f, subtitleTrackHeightDp(0).value, 0.01f)
        assertEquals(34f, subtitleTrackHeightDp(1).value, 0.01f)
        assertEquals(68f, subtitleTrackHeightDp(2).value, 0.01f)
        assertEquals(102f, subtitleTrackHeightDp(3).value, 0.01f)
        assertEquals(102f, subtitleTrackHeightDp(9).value, 0.01f)
    }

    @Test
    fun `assignAudioLanes 将重叠音频自动错层排布且高度对齐`() {
        val a1 = com.liverec.desktop.editing.ClipAudioSegment(
            id = "a1",
            source = com.liverec.desktop.editing.ClipSource.file("media/bgm.mp3"),
            range = com.liverec.desktop.editing.ClipRange(0L, 10_000L),
            startAtMillis = 0L,
        )
        val a2 = com.liverec.desktop.editing.ClipAudioSegment(
            id = "a2",
            source = com.liverec.desktop.editing.ClipSource.file("media/sfx.wav"),
            range = com.liverec.desktop.editing.ClipRange(0L, 3_000L),
            startAtMillis = 4_000L,
        )
        val a3 = com.liverec.desktop.editing.ClipAudioSegment(
            id = "a3",
            source = com.liverec.desktop.editing.ClipSource.file("media/sfx2.wav"),
            range = com.liverec.desktop.editing.ClipRange(0L, 2_000L),
            startAtMillis = 8_000L,
        )
        val (assignments, laneCount) = assignAudioLanes(listOf(a1, a2, a3))
        assertEquals(2, laneCount)
        assertEquals(0, assignments.first { it.segment.id == "a1" }.lane)
        assertEquals(1, assignments.first { it.segment.id == "a2" }.lane)
        assertEquals(1, assignments.first { it.segment.id == "a3" }.lane)
        assertEquals(32, audioTrackHeightDp(1))
        assertEquals(62, audioTrackHeightDp(2))
    }

    @Test
    fun `所有 UI 类字节码可被 JVM 正常加载且无 NON_LOCAL_RETURN 残留`() {
        val classLoader = EditorToolMode::class.java.classLoader
        val codeSourceRoot = File(EditorToolMode::class.java.protectionDomain.codeSource.location.toURI())
        assertTrue("编译输出应为目录: $codeSourceRoot", codeSourceRoot.isDirectory)
        val uiRoot = File(codeSourceRoot, "com/liverec/desktop/ui")
        assertTrue("未找到 UI 类目录: $uiRoot", uiRoot.isDirectory)

        val classFiles = uiRoot.walkTopDown().filter { it.isFile && it.extension == "class" }.toList()
        assertTrue("未扫描到任何 UI class 文件", classFiles.isNotEmpty())

        val loadedNames = mutableListOf<String>()
        val failures = mutableListOf<String>()
        for (file in classFiles) {
            val relative = file.relativeTo(codeSourceRoot).invariantSeparatorsPath
            val className = relative.removeSuffix(".class").replace('/', '.')
            loadedNames += className

            val rawAscii = String(file.readBytes(), Charsets.ISO_8859_1)
            if (rawAscii.contains("NON_LOCAL_RETURN")) {
                failures += "$className: 字节码含 NON_LOCAL_RETURN 残留"
            }

            try {
                Class.forName(className, false, classLoader)
            } catch (t: Throwable) {
                failures += "$className: ${t.javaClass.name}: ${t.message}"
            }
        }

        assertTrue(
            "未包含 SubtitleTrackContent 相关生成类",
            loadedNames.any { it.startsWith("com.liverec.desktop.ui.editing.SubtitleTrackViewKt\$SubtitleTrackContent\$") },
        )
        if (failures.isNotEmpty()) {
            fail("发现 ${failures.size} 个异常 UI 类:\n" + failures.joinToString("\n"))
        }
    }
}
