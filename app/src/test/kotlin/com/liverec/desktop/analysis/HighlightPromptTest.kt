package com.liverec.desktop.analysis

import com.liverec.desktop.translate.SubtitleBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HighlightPromptTest {

    private fun cue(start: Long, end: Long, src: String, dst: String = "") =
        SubtitleBridge.Cue(startMillis = start, endMillis = end, source = src, translation = dst)

    @Test
    fun `空时长返回空摘要`() {
        assertEquals("", buildTimelineDigest(emptyList(), emptyList(), 0L))
    }

    @Test
    fun `按分钟聚合弹幕数量与字幕`() {
        // 61000/62000 落在第 1 分钟（60　000~119　999）；125000 落在第 2 分钟
        val digest = buildTimelineDigest(
            subtitles = listOf(cue(65_000L, 70_000L, "你好啊")),
            danmakuTimes = listOf(61_000L, 62_000L, 125_000L),
            totalMillis = 180_000L,
        )
        assertTrue("实际：$digest", digest.contains("[01:00]") && digest.contains("2"))
        assertTrue("实际：$digest", digest.contains("[02:00]"))
        assertTrue("实际：$digest", digest.contains("你好啊"))
    }

    @Test
    fun `无字幕时标注无字幕`() {
        val digest = buildTimelineDigest(emptyList(), listOf(1_000L), 120_000L)
        assertTrue(digest.contains("（无字幕）"))
    }

    @Test
    fun `超预算时优先保留峰值分钟`() {
        // 100 分钟，第 50 分钟弹幕最多（其余分钟一条都没有）
        val times = buildList {
            repeat(50) { add(50 * 60_000L + it) }
            add(0L)
        }
        val digest = buildTimelineDigest(emptyList(), times, 100 * 60_000L, maxChars = 400)
        assertTrue("digest length ${digest.length}", digest.length <= 400)
        assertTrue("peak minute missing: $digest", digest.contains("[50:00]"))
    }

    @Test
    fun `提示词包含时长与无字幕声明`() {
        val prompt = buildPrompt("房间标题", "digest", hasSubtitles = false, totalMillis = 3_600_000L)
        assertTrue(prompt.contains("1 小时 0 分"))
        assertTrue(prompt.contains("只能凭弹幕"))
        assertTrue(prompt.contains("房间标题"))
    }

    @Test
    fun `有字幕时声明有字幕`() {
        val prompt = buildPrompt(null, "d", hasSubtitles = true, totalMillis = 600_000L)
        assertTrue(prompt.contains("逐分钟的语音字幕"))
    }

    @Test
    fun `解析标准 JSON`() {
        val raw = """[{"start": 10, "end": 40, "title": "笑点", "reason": "弹幕爆炸", "score": 90}]"""
        val items = parseHighlights(raw, 600_000L)
        assertEquals(1, items.size)
        assertEquals(10_000L, items[0].startMillis)
        assertEquals(40_000L, items[0].endMillis)
        assertEquals(90, items[0].score)
    }

    @Test
    fun `解析包在代码围栏里的 JSON`() {
        val raw = "好的，结果如下：\n```json\n[{\"start\": 1, \"end\": 2, \"title\": \"t\", \"reason\": \"r\", \"score\": 50}]\n```\n完毕"
        assertEquals(1, parseHighlights(raw, 600_000L).size)
    }

    @Test
    fun `超出总时长的建议被裁剪`() {
        val raw = """[{"start": 100, "end": 999, "title": "t", "reason": "r", "score": 50}]"""
        val items = parseHighlights(raw, 120_000L)
        assertEquals(120_000L, items[0].endMillis)
    }

    @Test
    fun `无效 JSON 返回空列表`() {
        assertTrue(parseHighlights("没有 json", 1000L).isEmpty())
        assertTrue(parseHighlights("[{\"start\": 5}]", 1000L).isEmpty())
    }

    @Test
    fun `编解码往返一致`() {
        val items = listOf(HighlightSuggestion(1_000L, 2_000L, "t", "r", 80))
        val text = encodeHighlights("deepseek-chat", items)
        val file = java.io.File.createTempFile("highlight", ".json")
        try {
            file.writeText(text)
            assertEquals(items, decodeHighlights(file))
        } finally {
            file.delete()
        }
    }

    @Test
    fun `endpoint 补齐`() {
        val openAi = com.liverec.desktop.data.AiProfile(
            protocol = com.liverec.desktop.data.AiProtocol.OPENAI,
            baseUrl = "https://api.deepseek.com/v1",
            model = "deepseek-chat",
        )
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            AiClient.buildEndpoint(openAi),
        )
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            AiClient.buildEndpoint(openAi.copy(baseUrl = "https://api.deepseek.com/v1/")),
        )
        assertEquals(
            "https://x/chat/completions",
            AiClient.buildEndpoint(openAi.copy(baseUrl = "https://x/chat/completions")),
        )
    }
}
