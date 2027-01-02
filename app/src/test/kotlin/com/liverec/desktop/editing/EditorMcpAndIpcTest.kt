package com.liverec.desktop.editing

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class EditorMcpAndIpcTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `mcp server handles initialize tools list and tool calls over stdio cleanly`() {
        val workspace = tempFolder.newFolder("mcp-ws")
        val host = StandaloneEditorHost(workspaceDir = workspace, ffmpegPathOverride = "ffmpeg")
        val server = EditorMcpServer(EditorCommands(host))

        val inputLines = listOf(
            JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "initialize").put("params", JSONObject()).toString(),
            JSONObject().put("jsonrpc", "2.0").put("method", "notifications/initialized").toString(),
            JSONObject().put("jsonrpc", "2.0").put("id", 2).put("method", "tools/list").toString(),
            JSONObject().put("jsonrpc", "2.0").put("id", 3).put("method", "tools/call")
                .put("params", JSONObject().put("name", "editor_create_project")
                    .put("arguments", JSONObject().put("name", "MCP 草稿"))).toString(),
            JSONObject().put("jsonrpc", "2.0").put("id", 4).put("method", "tools/call")
                .put("params", JSONObject().put("name", "editor_list_projects")
                    .put("arguments", JSONObject())).toString(),
        ).joinToString("\n", postfix = "\n")

        val out = ByteArrayOutputStream()
        server.serveStdio(
            input = ByteArrayInputStream(inputLines.toByteArray(Charsets.UTF_8)),
            output = out,
        )

        val responses = out.toString(Charsets.UTF_8).lines().filter { it.isNotBlank() }.map { JSONObject(it) }
        // notifications/initialized 不返回消息，所以共 4 条响应
        assertEquals(4, responses.size)
        assertEquals("2024-11-05", responses[0].getJSONObject("result").getString("protocolVersion"))
        assertTrue(responses[1].getJSONObject("result").getJSONArray("tools").length() >= 15)
        val createPayload = JSONObject(
            responses[2].getJSONObject("result").getJSONArray("content").getJSONObject(0).getString("text"),
        )
        assertTrue(createPayload.getBoolean("ok"))
        assertFalse(responses[2].getJSONObject("result").getBoolean("isError"))
        val listPayload = JSONObject(
            responses[3].getJSONObject("result").getJSONArray("content").getJSONObject(0).getString("text"),
        )
        assertEquals(1, listPayload.getJSONObject("data").getJSONArray("projects").length())
    }

    @Test
    fun `mcp returns null for notification and error for invalid json or unknown method`() {
        val host = StandaloneEditorHost(workspaceDir = tempFolder.newFolder("mcp-err"), ffmpegPathOverride = "ffmpeg")
        val server = EditorMcpServer(EditorCommands(host))
        assertNull(server.handleRawMessage("""{"jsonrpc":"2.0","method":"notifications/initialized"}"""))
        val parseErr = server.handleRawMessage("{broken")
        assertEquals(-32700, parseErr!!.getJSONObject("error").getInt("code"))
        val badVer = server.handleRawMessage("""{"jsonrpc":"1.0","id":2,"method":"ping"}""")
        assertEquals(-32600, badVer!!.getJSONObject("error").getInt("code"))
        val unknownErr = server.handleRawMessage("""{"jsonrpc":"2.0","id":9,"method":"foo/bar"}""")
        assertEquals(-32601, unknownErr!!.getJSONObject("error").getInt("code"))
    }

    @Test
    fun `reload ipc authenticates token and delivers project reload notification`() {
        val workspace = tempFolder.newFolder("ipc-ws")
        val latch = CountDownLatch(1)
        val receivedId = AtomicReference<String?>()
        val server = EditorReloadIpc.startServer(workspace) { id ->
            receivedId.set(id)
            latch.countDown()
        }
        assertNotNull(server)
        try {
            val files = EditorReloadIpc.endpointDir(workspace).listFiles()
            assertTrue(files != null && files.isNotEmpty())
            val notified = EditorReloadIpc.notifyProjectChanged(workspace, "20270102_143000")
            assertTrue(notified)
            assertTrue(latch.await(2, TimeUnit.SECONDS))
            assertEquals("20270102_143000", receivedId.get())
        } finally {
            server!!.close()
        }
        val remaining = EditorReloadIpc.endpointDir(workspace).listFiles()?.filter { it.isFile } ?: emptyList()
        assertTrue(remaining.isEmpty())
    }
}
