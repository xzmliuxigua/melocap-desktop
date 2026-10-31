package com.liverec.desktop.analysis

import com.liverec.desktop.data.AiProfile
import com.liverec.desktop.data.AiProtocol
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiProtocolTest {

    private fun profile(
        protocol: AiProtocol,
        baseUrl: String,
        model: String = "m",
        headers: String = "",
    ) = AiProfile(protocol = protocol, baseUrl = baseUrl, model = model, customHeaders = headers)

    // ─────────── 端点拼接 ───────────

    @Test
    fun `OpenAI 端点自动补 chat-completions`() {
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            AiClient.buildEndpoint(profile(AiProtocol.OPENAI, "https://api.deepseek.com/v1")),
        )
        // 末尾斜杠不影响
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            AiClient.buildEndpoint(profile(AiProtocol.OPENAI, "https://api.deepseek.com/v1/")),
        )
        // 已带路径就不重复拼
        assertEquals(
            "https://x/chat/completions",
            AiClient.buildEndpoint(profile(AiProtocol.OPENAI, "https://x/chat/completions")),
        )
    }

    @Test
    fun `Anthropic 端点补 messages`() {
        assertEquals(
            "https://api.anthropic.com/v1/messages",
            AiClient.buildEndpoint(profile(AiProtocol.ANTHROPIC, "https://api.anthropic.com/v1")),
        )
    }

    @Test
    fun `Gemini 把模型名放进路径`() {
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent",
            AiClient.buildEndpoint(
                profile(AiProtocol.GEMINI, "https://generativelanguage.googleapis.com/v1beta", "gemini-2.5-flash"),
            ),
        )
    }

    @Test
    fun `空 Base URL 直接报错`() {
        val error = runCatching {
            AiClient.buildEndpoint(profile(AiProtocol.OPENAI, ""))
        }.exceptionOrNull()
        assertTrue("应当抛异常，实际 $error", error is IllegalArgumentException)
    }

    // ─────────── 请求体 ───────────

    @Test
    fun `OpenAI 请求体是 messages 结构`() {
        val request = AiClient.buildRequest(profile(AiProtocol.OPENAI, "https://x/v1"), "k", "你好")
        assertEquals("Bearer k", request.header("Authorization"))
        val body = JSONObject(request.bodyText())
        assertEquals("m", body.getString("model"))
        assertEquals("user", body.getJSONArray("messages").getJSONObject(0).getString("role"))
        assertEquals("你好", body.getJSONArray("messages").getJSONObject(0).getString("content"))
    }

    @Test
    fun `Anthropic 用 x-api-key 与版本头`() {
        val request = AiClient.buildRequest(profile(AiProtocol.ANTHROPIC, "https://api.anthropic.com/v1"), "k", "hi")
        assertEquals("k", request.header("x-api-key"))
        assertEquals("2023-06-01", request.header("anthropic-version"))
        // 不该同时塞 Bearer
        assertEquals(null, request.header("Authorization"))
        val body = JSONObject(request.bodyText())
        assertTrue("应当有 max_tokens", body.has("max_tokens"))
    }

    @Test
    fun `Gemini 用 x-goog-api-key 与 contents`() {
        val request = AiClient.buildRequest(
            profile(AiProtocol.GEMINI, "https://generativelanguage.googleapis.com/v1beta", "gemini-2.5-flash"),
            "k",
            "hi",
        )
        assertEquals("k", request.header("x-goog-api-key"))
        val body = JSONObject(request.bodyText())
        val text = body.getJSONArray("contents")
            .getJSONObject(0)
            .getJSONArray("parts")
            .getJSONObject(0)
            .getString("text")
        assertEquals("hi", text)
    }

    @Test
    fun `自定义请求头里的 key 占位符被替换`() {
        val request = AiClient.buildRequest(
            profile(AiProtocol.CUSTOM, "https://gw/v1", headers = "X-Api-Key: {key}\nX-Team: abc"),
            "secret",
            "hi",
        )
        assertEquals("secret", request.header("X-Api-Key"))
        assertEquals("abc", request.header("X-Team"))
        // 有自定义头时不再兜底塞 Bearer
        assertEquals(null, request.header("Authorization"))
    }

    @Test
    fun `自定义请求头留空时兜底用 Bearer`() {
        val request = AiClient.buildRequest(profile(AiProtocol.CUSTOM, "https://gw/v1"), "secret", "hi")
        assertEquals("Bearer secret", request.header("Authorization"))
    }

    // ─────────── 响应解析 ───────────

    @Test
    fun `解析 OpenAI 响应`() {
        val body = """{"choices":[{"message":{"role":"assistant","content":"你好"}}]}"""
        assertEquals("你好", AiClient.extractText(AiProtocol.OPENAI, body))
    }

    @Test
    fun `解析 Anthropic 响应只取 text 块`() {
        val body = """{"content":[{"type":"thinking","thinking":"…"},{"type":"text","text":"结果"}]}"""
        assertEquals("结果", AiClient.extractText(AiProtocol.ANTHROPIC, body))
    }

    @Test
    fun `解析 Gemini 响应拼接多个 part`() {
        val body = """{"candidates":[{"content":{"parts":[{"text":"甲"},{"text":"乙"}]}}]}"""
        assertEquals("甲乙", AiClient.extractText(AiProtocol.GEMINI, body))
    }

    @Test
    fun `响应结构不符返回空串而不是抛异常`() {
        assertEquals("", AiClient.extractText(AiProtocol.OPENAI, "<html>502</html>"))
        assertEquals("", AiClient.extractText(AiProtocol.ANTHROPIC, "{}"))
        assertEquals("", AiClient.extractText(AiProtocol.GEMINI, "{\"candidates\":[]}"))
    }

    // ─────────── 自定义请求头解析 ───────────

    @Test
    fun `请求头解析忽略空行与无冒号行`() {
        val parsed = AiClient.parseCustomHeaders("\nA: 1\n\n乱写\nB:2\n")
        assertEquals(listOf("A" to "1", "B" to "2"), parsed)
    }

    // ─────────── 配置兜底 ───────────

    @Test
    fun `空 URL 与空模型名被补成协议默认值`() {
        val p = AiProfile(protocol = AiProtocol.OPENAI, baseUrl = "", model = "").sanitized()
        assertEquals(AiProfile.DEFAULT_BASE_URL, p.baseUrl)
        assertEquals(AiProfile.DEFAULT_MODEL, p.model)
    }

    @Test
    fun `空名称被补成未命名配置`() {
        assertEquals("未命名配置", AiProfile(name = "   ").sanitized().name)
    }

    private fun okhttp3.Request.bodyText(): String {
        val buffer = okio.Buffer()
        body!!.writeTo(buffer)
        return buffer.readUtf8()
    }
}
