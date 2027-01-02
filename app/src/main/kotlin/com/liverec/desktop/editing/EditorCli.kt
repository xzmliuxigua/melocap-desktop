package com.liverec.desktop.editing

import com.liverec.desktop.core.AppLog
import org.json.JSONObject
import java.io.File
import kotlin.system.exitProcess

/**
 * 独立无界面剪辑 CLI 与 MCP 入口。
 *
 * 可直接独立运行：
 *   `java -cp ... com.liverec.desktop.editing.EditorCliMain list --workspace E:\MyEditor`
 * 也可通过主程序转发：
 *   `MeloCap --editor-cli ...` / `MeloCap --editor-mcp ...`
 */
object EditorCliMain {
    @JvmStatic
    fun main(args: Array<String>) {
        val code = EditorCli.run(args)
        exitProcess(code)
    }
}

object EditorCli {
    fun run(args: Array<String>): Int {
        val parsed = parseArgs(args)
        val workspaceDir = parsed.options["workspace"]?.let(::File)
            ?: EditorHostRegistry.current().editingRoot()
        val recordingsDir = parsed.options["recordings"]?.let(::File)
        val ffmpegOverride = parsed.options["ffmpeg"]
        val host = if (parsed.options.containsKey("workspace") || parsed.options.containsKey("recordings") || parsed.options.containsKey("ffmpeg")) {
            StandaloneEditorHost(
                workspaceDir = workspaceDir,
                customRecordingsRoot = recordingsDir ?: EditorHostRegistry.current().recordingsRoot().takeIf { !parsed.options.containsKey("workspace") },
                ffmpegPathOverride = ffmpegOverride,
            ).also { EditorHostRegistry.install(it) }
        } else {
            EditorHostRegistry.current()
        }

        val command = parsed.positionals.firstOrNull()?.lowercase() ?: "help"
        if (command == "help" || command == "--help" || command == "-h") {
            writeStdoutUtf8(usageText())
            return 0
        }

        val commands = EditorCommands(host)
        if (command == "mcp") {
            val logFile = File(host.editingRoot(), ".logs/editor-mcp.log")
            EditorMcpServer(commands).serveStdio(logFile = logFile)
            return 0
        }

        // CLI 正常输出走 stdout；把诊断日志定向到文件避免污染 JSON 管道
        AppLog.setConsoleOutputEnabled(false)
        runCatching { AppLog.attachFile(File(host.editingRoot(), ".logs/editor-cli.log")) }

        val result = when (command) {
            "tools" -> commands.execute("tools.list")
            "list" -> commands.execute("project.list")
            "films" -> commands.execute("film.list")
            "create" -> commands.execute(
                "project.create",
                JSONObject().put("name", parsed.options["name"] ?: parsed.positionals.getOrNull(1) ?: "未命名剪辑"),
            )
            "get" -> commands.execute(
                "project.get",
                JSONObject().put("projectId", parsed.projectId(1)),
            )
            "summary" -> commands.execute(
                "project.summary",
                JSONObject().put("projectId", parsed.projectId(1)),
            )
            "rename" -> commands.execute(
                "project.rename",
                JSONObject()
                    .put("projectId", parsed.projectId(1))
                    .put("name", parsed.options["name"] ?: parsed.positionals.getOrNull(2).orEmpty()),
            )
            "delete" -> commands.execute(
                "project.delete",
                JSONObject()
                    .put("projectId", parsed.projectId(1))
                    .put("confirm", parsed.flags.contains("confirm")),
            )
            "snapshots" -> commands.execute(
                "project.snapshots",
                JSONObject().put("projectId", parsed.projectId(1)),
            )
            "undo" -> commands.execute(
                "project.undo",
                JSONObject().put("projectId", parsed.projectId(1)),
            )
            "redo" -> commands.execute(
                "project.redo",
                JSONObject().put("projectId", parsed.projectId(1)),
            )
            "peaks" -> commands.execute(
                "danmaku.peaks",
                JSONObject()
                    .put("projectId", parsed.projectId(1))
                    .put("topN", parsed.options["top"]?.toIntOrNull() ?: 5),
            )
            "speechcut" -> {
                val apply = parsed.flags.contains("apply")
                commands.execute(
                    if (apply) "speechcut.apply" else "speechcut.analyze",
                    JSONObject()
                        .put("projectId", parsed.projectId(1))
                        .put("minPauseMillis", parsed.options["min-pause"]?.toLongOrNull() ?: 600L),
                )
            }
            "exec" -> {
                val projectId = parsed.projectId(1)
                val action = parsed.options["action"] ?: parsed.positionals.getOrNull(2).orEmpty()
                val rawJson = parsed.options["json"]
                    ?: parsed.options["file"]?.let { File(it).readText(Charsets.UTF_8) }
                    ?: "{}"
                val params = runCatching { JSONObject(rawJson) }.getOrElse {
                    return printError("JSON 参数解析失败：${it.message}", parsed.flags.contains("json-out"))
                }
                if (projectId.isNotBlank() && !params.has("projectId")) params.put("projectId", projectId)
                commands.execute(action, params)
            }
            "batch" -> {
                val projectId = parsed.projectId(1)
                val filePath = parsed.options["file"]
                    ?: return printError("batch 命令需传入 --file <edits.json>", true)
                val text = runCatching { File(filePath).readText(Charsets.UTF_8) }.getOrElse {
                    return printError("读取批处理文件失败：${it.message}", true)
                }
                val root = runCatching {
                    val trimmed = text.trim()
                    if (trimmed.startsWith("[")) JSONObject().put("operations", org.json.JSONArray(trimmed))
                    else JSONObject(trimmed)
                }.getOrElse {
                    return printError("批处理 JSON 格式错误：${it.message}", true)
                }
                if (projectId.isNotBlank() && !root.has("projectId")) root.put("projectId", projectId)
                commands.execute("batch.apply", root)
            }
            "export" -> {
                val projectId = parsed.projectId(1)
                val params = JSONObject()
                    .put("projectId", projectId)
                    .put("preview", parsed.flags.contains("preview"))
                    .put("overwrite", parsed.flags.contains("overwrite"))
                parsed.options["out"]?.let { params.put("outPath", it) }
                commands.execute("export.run", params)
            }
            else -> EditorCommandResult.fail("未知子命令：$command（运行 help 查看用法）")
        }

        val jsonText = result.toJson().toString(2)
        writeStdoutUtf8(jsonText)
        return if (result.ok) 0 else 1
    }

    private fun writeStdoutUtf8(text: String) {
        val out = java.io.BufferedWriter(java.io.OutputStreamWriter(System.out, Charsets.UTF_8))
        out.write(text)
        out.write("\n")
        out.flush()
    }

    private fun printError(msg: String, asJson: Boolean): Int {
        if (asJson) writeStdoutUtf8(EditorCommandResult.fail(msg).toJson().toString(2))
        else System.err.println(msg)
        return 1
    }

    private data class ParsedArgs(
        val positionals: List<String>,
        val options: Map<String, String>,
        val flags: Set<String>,
    ) {
        fun projectId(posIndex: Int): String = options["project"] ?: positionals.getOrNull(posIndex).orEmpty()
    }

    private fun parseArgs(args: Array<String>): ParsedArgs {
        val positionals = mutableListOf<String>()
        val options = mutableMapOf<String, String>()
        val flags = mutableSetOf<String>()
        var i = 0
        while (i < args.size) {
            val a = args[i]
            if (a.startsWith("--")) {
                val eq = a.indexOf('=')
                if (eq > 2) {
                    options[a.substring(2, eq)] = a.substring(eq + 1)
                } else {
                    val key = a.substring(2)
                    if (key in KNOWN_FLAGS) {
                        flags += key
                    } else if (i + 1 < args.size && !args[i + 1].startsWith("--")) {
                        options[key] = args[++i]
                    } else {
                        flags += key
                    }
                }
            } else {
                positionals += a
            }
            i++
        }
        return ParsedArgs(positionals, options, flags)
    }

    private val KNOWN_FLAGS = setOf("apply", "preview", "overwrite", "confirm", "json-out")

    private fun usageText(): String = """
        西瓜剪辑无界面 CLI / MCP（MeloCap Editor）
        用法:
          list [--workspace <dir>]                         列出草稿
          create --name <名称> [--workspace <dir>]          新建草稿
          summary <projectId>                              查看草稿结构摘要
          get <projectId>                                  查看完整草稿 JSON
          rename <projectId> --name <新名称>                重命名草稿
          delete <projectId> --confirm                     删除草稿（不删原录像）
          snapshots <projectId>                            查看撤销/重做快照
          undo <projectId> / redo <projectId>              撤销 / 重做
          peaks <projectId> [--top 5]                      提取弹幕高能波峰
          speechcut <projectId> [--apply] [--min-pause N]  智能剪口播分析或执行
          exec <projectId> <action> --json '{...}'         执行任意单条命令
          batch <projectId> --file edits.json              单事务原子批量编辑
          export <projectId> [--preview] [--out <path>]    无界面导出 MP4
          films                                            列出已导出成片
          tools                                            列出全部命令清单
          mcp [--workspace <dir>] [--recordings <dir>]     启动 MCP stdio 服务
    """.trimIndent()
}
