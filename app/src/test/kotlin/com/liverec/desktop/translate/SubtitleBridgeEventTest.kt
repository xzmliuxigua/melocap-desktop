package com.liverec.desktop.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 字幕桥输出的逐行 JSON 解析。
 *
 * 这个解析器是子进程与 UI 之间**唯一**的契约面。解析错了不会报错：
 * 进度条不动、字幕数显示为 0，而用户只会看到「跑完了但没东西」。
 */
class SubtitleBridgeEventTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `解析进度事件`() {
        val event = SubtitleBridgeEvent.parse(
            """{"stage": "extracting", "fraction": 0.4245, "kind": "progress"}"""
        )
        assertEquals(SubtitleBridgeEvent.Progress("extracting", 0.4245f), event)
    }

    @Test
    fun `解析分段事件`() {
        val event = SubtitleBridgeEvent.parse(
            """{"index": 1, "startMs": 736, "endMs": 2112, "source": "なやす。", "translation": "晚安。", "kind": "segment"}"""
        )
        assertEquals(
            SubtitleBridgeEvent.Segment(
                index = 1,
                startMs = 736L,
                endMs = 2112L,
                source = "なやす。",
                translation = "晚安。",
            ),
            event,
        )
    }

    @Test
    fun `解析字幕落盘事件`() {
        val event = SubtitleBridgeEvent.parse(
            """{"path": "E:\\out\\a.srt", "cues": 3, "durationMs": 7067, "segments": 3, "failedTranslations": 0, "kind": "srt"}"""
        )
        assertEquals(
            SubtitleBridgeEvent.SrtWritten(
                path = "E:\\out\\a.srt",
                cues = 3,
                durationMs = 7067L,
                segments = 3,
                failedTranslations = 0,
            ),
            event,
        )
    }

    @Test
    fun `解析压制完成事件`() {
        val event = SubtitleBridgeEvent.parse(
            """{"path": "E:\\out\\a.翻译.mp4", "kind": "burned"}"""
        )
        assertEquals(SubtitleBridgeEvent.Burned("E:\\out\\a.翻译.mp4"), event)
    }

    @Test
    fun `解析错误事件`() {
        val event = SubtitleBridgeEvent.parse(
            """{"message": "识别失败", "detail": "trace", "kind": "error"}"""
        )
        assertEquals(SubtitleBridgeEvent.Error("识别失败", "trace"), event)
    }

    @Test
    fun `解析完成事件`() {
        val event = SubtitleBridgeEvent.parse("""{"elapsedSec": 2.53, "kind": "done"}""")
        assertEquals(SubtitleBridgeEvent.Done(2.53f), event)
    }

    @Test
    fun `识别不了的行返回 null`() {
        // 子进程会把库里 print 的日志也写到 stdout（比如
        // "[Transcriber] 从本地加载 ..."）。那些行必须被忽略，
        // 而不是当成错误把整个任务判死。
        assertNull(SubtitleBridgeEvent.parse("[Transcriber] sherpa-onnx 就绪"))
        assertNull(SubtitleBridgeEvent.parse(""))
        assertNull(SubtitleBridgeEvent.parse("{坏掉的 json"))
        // 合法 JSON 但没有我们认识的 kind
        assertNull(SubtitleBridgeEvent.parse("""{"kind": "unknown", "x": 1}"""))
    }

    @Test
    fun `警告事件不会中断任务`() {
        val event = SubtitleBridgeEvent.parse("""{"message": "压制失败：xx", "kind": "warn"}""")
        assertEquals(SubtitleBridgeEvent.Warning("压制失败：xx"), event)
    }

    // ──────────────────── 产物路径 ────────────────────

    @Test
    fun `srt 与视频同名同目录`() {
        val video = File("E:/rec/abc.mp4")
        assertEquals(File("E:/rec/abc.srt"), SubtitleBridge.srtFor(video))
    }

    @Test
    fun `压制版不会覆盖原视频`() {
        val video = File("E:/rec/abc.mp4")
        assertEquals(File("E:/rec/abc.翻译.mp4"), SubtitleBridge.burnedFor(video))
    }

    @Test
    fun `已有字幕时能识别出来`() {
        val dir = tempFolder.newFolder("rec")
        val video = File(dir, "abc.mp4").apply { writeBytes(ByteArray(16)) }
        assertTrue(!SubtitleBridge.srtFor(video).exists())
        SubtitleBridge.srtFor(video).writeText("1\n00:00:00,000 --> 00:00:01,000\nx")
        assertTrue(SubtitleBridge.srtFor(video).isFile)
    }
}
