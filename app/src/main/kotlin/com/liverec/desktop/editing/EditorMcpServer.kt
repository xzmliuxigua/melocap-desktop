package com.liverec.desktop.editing

import com.liverec.desktop.core.AppLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter

/**
 * 标准 Model Context Protocol (MCP) stdio JSON-RPC 2.0 服务端（协议 `2024-11-05`）。
 *
 * 设计要点：
 * - 零新增第三方依赖，直接复用 `org.json` 与 [EditorCommands]；
 * - **严格保护 stdout**：启动时强制关闭控制台日志输出并定向到工作区 `.logs/editor-mcp.log`，
 *   确保标准输出流只出现合法的换行分隔 JSON-RPC 消息。
 */
class EditorMcpServer(
    private val commands: EditorCommands,
) {
    fun serveStdio(
        input: InputStream = System.`in`,
        output: OutputStream = System.out,
        logFile: File? = null,
    ) {
        AppLog.setConsoleOutputEnabled(false)
        if (logFile != null) {
            runCatching {
                logFile.parentFile?.mkdirs()
                AppLog.attachFile(logFile)
            }
        }
        val reader = BufferedReader(InputStreamReader(input, Charsets.UTF_8))
        val writer = BufferedWriter(OutputStreamWriter(output, Charsets.UTF_8))
        while (true) {
            val line = reader.readLine() ?: break
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val responseText = if (trimmed.startsWith("[")) {
                handleBatchRaw(trimmed)
            } else {
                handleRawMessage(trimmed)?.toString()
            } ?: continue
            writer.write(responseText)
            writer.write("\n")
            writer.flush()
        }
    }

    private fun handleBatchRaw(raw: String): String? {
        val arr = runCatching { JSONArray(raw) }.getOrNull()
            ?: return jsonRpcError(JSONObject.NULL, -32700, "Parse error: invalid JSON array").toString()
        if (arr.length() == 0) {
            return jsonRpcError(JSONObject.NULL, -32600, "Invalid Request: empty batch").toString()
        }
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i)
            val resp = if (item == null) {
                jsonRpcError(JSONObject.NULL, -32600, "Invalid Request")
            } else {
                handleRawMessage(item.toString())
            }
            if (resp != null) out.put(resp)
        }
        return if (out.length() == 0) null else out.toString()
    }

    /** 处理单条 JSON-RPC 消息（纯方法，方便单测直接调用验证协议合规性）。 */
    fun handleRawMessage(raw: String): JSONObject? {
        val req = runCatching { JSONObject(raw) }.getOrNull()
            ?: return jsonRpcError(JSONObject.NULL, -32700, "Parse error: invalid JSON")
        val hasId = req.has("id") && !req.isNull("id")
        val id = if (hasId) req.get("id") else JSONObject.NULL
        if (req.optString("jsonrpc", "") != "2.0") {
            return jsonRpcError(id, -32600, "Invalid Request: jsonrpc must be 2.0")
        }
        val method = req.optString("method", "")
        if (method.isBlank()) {
            return jsonRpcError(id, -32600, "Invalid Request: missing method")
        }
        val params = req.optJSONObject("params") ?: JSONObject()

        return when (method) {
            "initialize" -> {
                if (!hasId) return null
                jsonRpcResult(
                    id,
                    JSONObject()
                        .put("protocolVersion", PROTOCOL_VERSION)
                        .put(
                            "capabilities",
                            JSONObject().put("tools", JSONObject().put("listChanged", false)),
                        )
                        .put(
                            "serverInfo",
                            JSONObject()
                                .put("name", SERVER_NAME)
                                .put("version", SERVER_VERSION),
                        ),
                )
            }
            "notifications/initialized", "notifications/cancelled" -> null
            "ping" -> if (!hasId) null else jsonRpcResult(id, JSONObject())
            "tools/list" -> if (!hasId) null else jsonRpcResult(id, JSONObject().put("tools", toolDefinitions()))
            "tools/call" -> {
                if (!hasId) return null
                handleToolCall(id, params)
            }
            else -> {
                if (!hasId) null else jsonRpcError(id, -32601, "Method not found: $method")
            }
        }
    }

    private fun handleToolCall(id: Any, params: JSONObject): JSONObject {
        val toolName = params.optString("name", "").trim()
        val args = params.optJSONObject("arguments") ?: JSONObject()
        val result = when (toolName) {
            "editor_list_projects" -> commands.execute("project.list", args)
            "editor_create_project" -> commands.execute("project.create", args)
            "editor_get_summary" -> commands.execute("project.summary", args)
            "editor_get_project" -> commands.execute("project.get", args)
            "editor_list_media" -> commands.execute("media.list", args)
            "editor_import_media" -> commands.execute("media.import", args)
            "editor_danmaku_peaks" -> commands.execute("danmaku.peaks", args)
            "editor_danmaku_gifts" -> commands.execute("danmaku.gifts", args)
            "editor_list_subtitles" -> commands.execute("subtitle.list", args)
            "editor_analyze_speechcut" -> commands.execute("speechcut.analyze", args)
            "editor_apply_speechcut" -> commands.execute("speechcut.apply", args)
            "editor_add_clip" -> commands.execute("clip.add", args)
            "editor_batch_edit" -> commands.execute("batch.apply", args)
            "editor_exec" -> {
                val action = args.optString("action", "").trim()
                if (action.isBlank()) {
                    EditorCommandResult.fail("缺少 action 参数")
                } else {
                    val merged = JSONObject(args.optJSONObject("params")?.toString() ?: "{}")
                    if (args.has("projectId") && !merged.has("projectId")) {
                        merged.put("projectId", args.optString("projectId"))
                    }
                    commands.execute(action, merged)
                }
            }
            "editor_undo" -> commands.execute("project.undo", args)
            "editor_redo" -> commands.execute("project.redo", args)
            "editor_export_plan" -> commands.execute("export.plan", args)
            "editor_export" -> commands.execute("export.run", args)
            "editor_list_films" -> commands.execute("film.list", args)
            else -> EditorCommandResult.fail("未知工具：$toolName")
        }
        val text = result.toJson().toString()
        val payload = JSONObject()
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
            .put("isError", !result.ok)
        return jsonRpcResult(id, payload)
    }

    private fun jsonRpcResult(id: Any, result: JSONObject): JSONObject = JSONObject()
        .put("jsonrpc", "2.0")
        .put("id", id)
        .put("result", result)

    private fun jsonRpcError(id: Any, code: Int, message: String): JSONObject = JSONObject()
        .put("jsonrpc", "2.0")
        .put("id", id)
        .put("error", JSONObject().put("code", code).put("message", message))

    companion object {
        const val PROTOCOL_VERSION = "2024-11-05"
        const val SERVER_NAME = "melocap-editor"
        const val SERVER_VERSION = "1.0.0"

        fun toolDefinitions(): JSONArray = JSONArray().apply {
            put(tool("editor_list_projects", "列出当前工作区的所有剪辑草稿及基础时长/轨道统计", schema()))
            put(tool("editor_create_project", "新建空白剪辑草稿", schema(
                props = JSONObject().put("name", strProp("草稿名称")),
                required = listOf("name"),
            )))
            put(tool("editor_get_summary", "获取草稿结构化摘要（主轨片段、音频/文字/画中画/标记、字幕数、撤销快照数）", schema(
                props = JSONObject().put("projectId", strProp("草稿 ID")),
                required = listOf("projectId"),
            )))
            put(tool("editor_get_project", "获取草稿完整 JSON 数据", schema(
                props = JSONObject().put("projectId", strProp("草稿 ID")),
                required = listOf("projectId"),
            )))
            put(tool("editor_list_media", "列出可用录播场次及指定草稿内已导入的外部素材", schema(
                props = JSONObject().put("projectId", strProp("可选草稿 ID")),
            )))
            put(tool("editor_import_media", "安全拷贝外部本地视频/音频/图片到草稿 media/ 目录（不改原文件）", schema(
                props = JSONObject()
                    .put("projectId", strProp("草稿 ID"))
                    .put("path", strProp("本地素材文件绝对路径")),
                required = listOf("projectId", "path"),
            )))
            put(tool("editor_danmaku_peaks", "分析草稿弹幕密度并返回高能波峰时间段，适合挑高光", schema(
                props = JSONObject()
                    .put("projectId", strProp("草稿 ID"))
                    .put("topN", intProp("返回峰值数量，默认 5"))
                    .put("buckets", intProp("分桶数，默认 60")),
                required = listOf("projectId"),
            )))
            put(tool("editor_danmaku_gifts", "提取草稿中的 B站礼物、大航海与 SC 高光打点", schema(
                props = JSONObject()
                    .put("projectId", strProp("草稿 ID"))
                    .put("minPriceRmb", intProp("最低金额（元），默认 10")),
                required = listOf("projectId"),
            )))
            put(tool("editor_list_subtitles", "分页读取草稿字幕列表（用于理解视频内容并决定剪辑方案）", schema(
                props = JSONObject()
                    .put("projectId", strProp("草稿 ID"))
                    .put("offset", intProp("起始索引，默认 0"))
                    .put("limit", intProp("最多返回条数，默认 200")),
                required = listOf("projectId"),
            )))
            put(tool("editor_analyze_speechcut", "分析可剪除的静音气口与口播水词（只预览不修改草稿）", schema(
                props = JSONObject()
                    .put("projectId", strProp("草稿 ID"))
                    .put("minPauseMillis", intProp("最小停顿阈值（毫秒），默认 600"))
                    .put("keepPausePaddingMillis", intProp("保留呼吸边距（毫秒），默认 120")),
                required = listOf("projectId"),
            )))
            put(tool("editor_apply_speechcut", "执行智能剪口播（自动存撤销快照，同步联动字幕与关联轨道）", schema(
                props = JSONObject()
                    .put("projectId", strProp("草稿 ID"))
                    .put("cutSilence", boolProp("是否剪静音停顿，默认 true"))
                    .put("cutFillers", boolProp("是否剪水词/重复句，默认 true"))
                    .put("minPauseMillis", intProp("最小停顿阈值（毫秒），默认 600"))
                    .put("keepPausePaddingMillis", intProp("保留呼吸边距（毫秒），默认 120")),
                required = listOf("projectId"),
            )))
            put(tool("editor_add_clip", "向主轨追加或按时间点插入视频/图片片段（支持入点出点打点截取）", schema(
                props = JSONObject()
                    .put("projectId", strProp("草稿 ID"))
                    .put("type", strProp("video 或 still，默认 video"))
                    .put("sourceKind", strProp("session 或 file"))
                    .put("sourceRef", strProp("录播相对路径或 media/xxx"))
                    .put("inMillis", intProp("源入点（毫秒），可选"))
                    .put("outMillis", intProp("源出点（毫秒），可选"))
                    .put("durationMillis", intProp("图片时长或片段时长（毫秒），可选"))
                    .put("atMillis", intProp("可选插入时间点（毫秒）")),
                required = listOf("projectId", "sourceRef"),
            )))
            put(tool("editor_batch_edit", "在单个撤销快照事务内原子执行多条剪辑命令（任意一步失败整批回滚）", schema(
                props = JSONObject()
                    .put("projectId", strProp("草稿 ID"))
                    .put(
                        "operations",
                        JSONObject()
                            .put("type", "array")
                            .put("description", "操作数组，每项含 action 和 params"),
                    ),
                required = listOf("projectId", "operations"),
            )))
            put(tool("editor_exec", "执行任意剪辑命令（完整命令列表：clip.*/audio.*/text.*/pip.*/marker.*/subtitle.*/canvas.set/editor_state.set/anchor.*）", schema(
                props = JSONObject()
                    .put("action", strProp("命令名称，如 clip.split / text.add / clip.set_transition"))
                    .put("projectId", strProp("草稿 ID（可选）"))
                    .put("params", JSONObject().put("type", "object").put("description", "命令参数对象")),
                required = listOf("action"),
            )))
            put(tool("editor_undo", "撤销最近一次 AI/CLI 对草稿的修改", schema(
                props = JSONObject().put("projectId", strProp("草稿 ID")),
                required = listOf("projectId"),
            )))
            put(tool("editor_redo", "重做已撤销的草稿修改", schema(
                props = JSONObject().put("projectId", strProp("草稿 ID")),
                required = listOf("projectId"),
            )))
            put(tool("editor_export_plan", "预检草稿导出计划（检测素材缺失、总时长与各轨道计数）", schema(
                props = JSONObject().put("projectId", strProp("草稿 ID")),
                required = listOf("projectId"),
            )))
            put(tool("editor_export", "无界面导出草稿为 MP4；建议先用 preview=true 出 720p 草稿供人工复核", schema(
                props = JSONObject()
                    .put("projectId", strProp("草稿 ID"))
                    .put("preview", boolProp("true=快速 720p 预览版，false=正式配置"))
                    .put("outPath", strProp("可选输出文件绝对路径"))
                    .put("overwrite", boolProp("是否允许覆盖已存在文件，默认 false")),
                required = listOf("projectId"),
            )))
            put(tool("editor_list_films", "列出当前工作区已导出的成片文件", schema()))
        }

        private fun tool(name: String, description: String, inputSchema: JSONObject): JSONObject = JSONObject()
            .put("name", name)
            .put("description", description)
            .put("inputSchema", inputSchema)

        private fun schema(
            props: JSONObject = JSONObject(),
            required: List<String> = emptyList(),
        ): JSONObject = JSONObject()
            .put("type", "object")
            .put("properties", props)
            .apply { if (required.isNotEmpty()) put("required", JSONArray(required)) }

        private fun strProp(desc: String) = JSONObject().put("type", "string").put("description", desc)
        private fun intProp(desc: String) = JSONObject().put("type", "integer").put("description", desc)
        private fun boolProp(desc: String) = JSONObject().put("type", "boolean").put("description", desc)
    }
}
