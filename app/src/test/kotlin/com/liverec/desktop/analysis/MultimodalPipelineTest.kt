package com.liverec.desktop.analysis

import com.liverec.desktop.data.*
import com.liverec.desktop.danmaku.*
import com.liverec.desktop.postprocess.FFmpegEngine
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

class MultimodalPipelineTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun `real frames go to vision model and merged evidence goes to separate analysis model`() = runBlocking {
        val ffmpeg = FFmpegEngine.resolveFfmpegPath()
        assumeTrue("FFmpeg unavailable", File(ffmpeg).isFile)
        val dir = temp.newFolder()
        val video = File(dir, "fixture.mp4")
        val log = File(dir, "ffmpeg.log")
        val process = ProcessBuilder(ffmpeg, "-v", "error", "-f", "lavfi", "-i", "testsrc2=size=320x180:rate=10",
            "-t", "2", "-c:v", "libx264", "-preset", "ultrafast", "-y", video.absolutePath)
            .redirectErrorStream(true).redirectOutput(log).start()
        try { assertTrue(process.waitFor(20, TimeUnit.SECONDS)); assertEquals(log.readText(), 0, process.exitValue()) }
        finally { if (process.isAlive) process.destroyForcibly() }
        val store = DanmakuStore.open(dir)
        store.append(DanmakuItem(1000, "精彩反杀", "测试", 1)); store.finish()
        File(dir, "session.srt").writeText("1\n00:00:00,200 --> 00:00:01,800\n守住了\n")
        val requests = CopyOnWriteArrayList<JSONObject>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { exchange ->
            val request = JSONObject(exchange.requestBody.bufferedReader().readText())
            requests += request
            val reply = if (request.getString("model") == "vision-test") "[1000 ms] 画面出现测试色块。"
                else """[{"start":0.2,"end":1.8,"title":"守住反杀","reason":"弹幕称赞反杀，字幕说守住了。","score":88}]"""
            val response = JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", reply)))).toString().toByteArray()
            exchange.sendResponseHeaders(200, response.size.toLong())
            exchange.responseBody.use { it.write(response) }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}/v1"
            val analysis = AiProfile(id="analysis", baseUrl=base, model="analysis-test", localNoKey=true)
            val vision = AiProfile(id="vision", baseUrl=base, model="vision-test", localNoKey=true)
            val config = MonitorConfig(aiProfiles=listOf(analysis,vision),activeAiProfileId="analysis",visionAiProfileId="vision",aiFrameCount=4,ffmpegPath=ffmpeg)
            val result = MultimodalHighlights.analyzeCore(listOf(video), dir, config, HighlightTemplate.DEFAULT, {})
            assertTrue(result.toString(), result is AiClient.Result.Ok)
            assertEquals(2, requests.size)
            val images = requests[0].getJSONArray("messages").getJSONObject(0).getJSONArray("content")
            assertEquals(4, (0 until images.length()).count { images.getJSONObject(it).optString("type") == "image_url" })
            val firstImage = images.getJSONObject(2).getJSONObject("image_url").getString("url")
            assertTrue(firstImage.startsWith("data:image/jpeg;base64,/9j/"))
            val prompt = requests[1].getJSONArray("messages").getJSONObject(0).getString("content")
            assertTrue(prompt.contains("精彩反杀")); assertTrue(prompt.contains("守住了")); assertTrue(prompt.contains("测试色块"))
            assertEquals(1, decodeHighlights(File(dir, "highlights.json")).size)
        } finally { server.stop(0) }
    }

    @Test fun `model selections survive config roundtrip without serializing API keys`() {
        val c = MonitorConfig(aiProfiles=listOf(AiProfile(id="a"),AiProfile(id="v",model="vision")),activeAiProfileId="a",visionAiProfileId="v",aiFrameCount=24)
        val encoded = ConfigCodec.encodeConfig(c)
        val decoded = ConfigCodec.decodeConfig(encoded)
        assertEquals(c.aiProfiles, decoded.aiProfiles)
        assertEquals("a", decoded.activeAiProfileId); assertEquals("v", decoded.visionAiProfileId)
        assertEquals(24, decoded.aiFrameCount)
        assertFalse(encoded.has("apiKey"))
    }
}
