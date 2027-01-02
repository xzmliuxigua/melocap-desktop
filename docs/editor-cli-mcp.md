# 西瓜剪辑工作台 · 独立模式、CLI 与 MCP 接入指南

> 本文介绍如何在不改动西瓜录制主逻辑的前提下，单独启动剪辑工作台、通过命令行（CLI）批量操作草稿，以及将剪辑内核以标准 **MCP（Model Context Protocol）** 服务接给 AI 助手（Claude Desktop、Cursor、Antigravity 等）。

---

## 1. 独立桌面模式（不启动录播监控）

无需拉起 `MonitorHost` 或抢占西瓜录制单实例锁，可直接以独立剪辑软件形态启动：

```bash
MeloCap.exe --editor --editor-workspace "D:\MyEditor" --editor-recordings "D:\LiveRecRecordings"
```

可选参数：
- `--editor-workspace <目录>`：独立工作区根目录（内部包含 `projects/` 与 `films/`），默认 `~/LiveRecEditing`。
- `--editor-recordings <目录>`：可选录播素材目录，不传时仅使用工作区内导入的本地素材。
- `--editor-project <projectId>`：直接打开指定草稿。
- `--ffmpeg <路径>`：显式指定 `ffmpeg` 可执行文件。

---

## 2. 无界面 CLI（脚本 / 批处理 / AI 终端调用）

既可通过主程序转发（`MeloCap --editor-cli ...`），也可直接运行 `com.liverec.desktop.editing.EditorCliMain` 或使用 [editor-cli.bat](file:///C:/Users/xzm/.gemini/antigravity/worktrees/AI！/align_jianying_workbench/scripts/editor-cli.bat)：

```bash
# 查看草稿列表 / 新建 / 查看结构摘要
editor-cli.bat list --workspace "D:\MyEditor"
editor-cli.bat create --name "高光混剪" --workspace "D:\MyEditor"
editor-cli.bat summary <projectId> --workspace "D:\MyEditor"

# 提取弹幕高能波峰（用于 AI 自动挑高光）
editor-cli.bat peaks <projectId> --top 5 --workspace "D:\MyEditor"

# 分析或执行智能剪口播（自动保存撤销快照，同步联动字幕与关联轨道）
editor-cli.bat speechcut <projectId> --workspace "D:\MyEditor"
editor-cli.bat speechcut <projectId> --apply --workspace "D:\MyEditor"

# 执行单条命令（如添加标题文字 / 添加转场 / 调整画幅 / 绑定锚点）
editor-cli.bat exec <projectId> text.add --json "{\"text\":\"高能预警\",\"startAtMillis\":1000,\"durationMillis\":3000}" --workspace "D:\MyEditor"

# 单事务原子批量编辑（任意一步失败整批回滚，不写盘）
editor-cli.bat batch <projectId> --file edits.json --workspace "D:\MyEditor"

# 撤销 / 重做（跨进程快照历史）
editor-cli.bat undo <projectId> --workspace "D:\MyEditor"
editor-cli.bat redo <projectId> --workspace "D:\MyEditor"

# 导出 720p 快速预览版 / 正式导出
editor-cli.bat export <projectId> --preview --workspace "D:\MyEditor"
```

---

## 3. MCP 接入（stdio JSON-RPC 2.0，协议 `2024-11-05`）

启动命令：

```bash
MeloCap.exe --editor-mcp --workspace "D:\MyEditor" --recordings "D:\LiveRecRecordings"
```

常见客户端配置示例（`mcpServers`）：

```json
{
  "mcpServers": {
    "melocap-editor": {
      "command": "E:\\AI\\toolchain\\jdk\\bin\\java.exe",
      "args": [
        "-Dfile.encoding=UTF-8",
        "-Dstdout.encoding=UTF-8",
        "-Dstdin.encoding=UTF-8",
        "-cp",
        "E:\\AI！\\app\\build\\compose\\jars\\MeloCap-windows-x64-2.0.jar",
        "com.liverec.desktop.editing.EditorCliMain",
        "mcp",
        "--workspace",
        "D:\\MyEditor",
        "--recordings",
        "D:\\LiveRecRecordings"
      ]
    }
  }
}
```

MCP 内置核心工具（共 19 个）：
- 查询与工程：`editor_list_projects`、`editor_create_project`、`editor_get_summary`、`editor_get_project`、`editor_list_media`、`editor_import_media`
- 分析与剪口播：`editor_danmaku_peaks`、`editor_danmaku_gifts`、`editor_list_subtitles`、`editor_analyze_speechcut`、`editor_apply_speechcut`
- 剪辑与撤销：`editor_add_clip`、`editor_batch_edit`、`editor_exec`、`editor_undo`、`editor_redo`
- 导出与成片：`editor_export_plan`、`editor_export`、`editor_list_films`

---

## 4. 安全护栏与热刷新

1. **自动快照回滚**：每次通过 CLI/MCP 修改草稿前，都会先写入 `<projectDir>/snapshots/undo/`，随时可 `undo`/`redo`（最多保留 30 份；剪口播同步备份字幕 JSONL）。
2. **绝不碰原录像**：删除草稿必须显式传 `confirm=true`；所有写入仅限草稿目录与导出目录；导出默认拒绝覆盖已有文件（需显式传 `overwrite=true`）。
3. **无感热刷新**：打开剪辑工作台时自动在 `127.0.0.1` 随机端口 + 随机 Token 监听 `<editingRoot>/.editor-ipc.json`。CLI/MCP 写盘后会发 `RELOAD` 通知：工作台无未保存改动时自动热刷新；有未保存改动时仅弹窗提醒，绝不覆盖你的手动编辑。
