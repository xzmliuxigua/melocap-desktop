# PC 端字幕与电脑版西瓜翻译联动设计

## 目标与已选方案

用户选择真正连接电脑版 `LiveTranslator.exe`。LiveRec 负责字幕任务、进度、文件和界面；识别与翻译由电脑版西瓜翻译的 EXE 执行。普通启动仍进入翻译软件 GUI，命令模式在 GUI、日志及崩溃处理器初始化前分流。

比较过仅增加“打开应用”按钮并继续运行源码 Python、真正新增 EXE 接口、在 LiveRec 内嵌模型三种方式。采用 EXE 接口，让普通发布包可用且模型仍由翻译软件管理；代价是两个项目需要配套升级。旧源码桥接已被替换，不能作为静默回退。

## 进程协议

```text
LiveTranslator.exe --liverec-cli capabilities --protocol 1 --request-id <UUID> --events <absolute-file>
LiveTranslator.exe --liverec-cli recognize --protocol 1 --request-id <UUID> --events <absolute-file> --cancel-file <absolute-file> --video <absolute-file> --language auto [--translate] [--allow-network]
LiveTranslator.exe --open-settings models
```

- 发布包使用 PyInstaller onedir、`console=False`；运行字幕无需源码或 Python 环境。
- 包旁 `liverec-cli.json` 包含产品、版本、协议、构建标识、EXE SHA-256 和模型设置入口能力。先验证静态标记再执行能力探测；不向未知旧 EXE 发送参数。摘要用于识别兼容包，不替代发布者签名。
- 独立任务目录保存 UTF-8 JSONL 事件、取消标记和诊断。参数通过数组传入，不做 shell 拼接。事件与输入/取消路径不得相同，不覆盖非空事件文件。
- 每条事件为只含标量字段的完整 JSON 对象，包含 `protocol=1`、`version`、`request_id`、递增 `seq`、`kind`。首事件 `hello` 包含 `product=live-translator`、`build_id` 和命令名。
- `capabilities` 检查模型、VAD、FFmpeg、ffprobe 和模型设置入口，不加载推理、不联网、不写配置。
- 运行事件为 `progress(stage,fraction)`、`warn(code,message)`、最终 `cue(s,e,x,y)`。唯一终态为 `done(count,duration_ms,no_speech)`、`error(code,message)` 或 `cancelled`。
- 每条换行并刷新。接收端保留跨块字节；拒绝非法 UTF-8、4MB 以上单行、截断末行、非整数时间/序号、错误请求、版本/构建不符、重复终态和数量不一致。
- 退出码 0 且有效 done 才接收结果。参数错误为 2，配置/依赖错误为 3，解码/识别错误为 4，取消为 5。
- 总识别超时六小时，能力探测 30 秒。取消先写标记，短暂等待后回收本任务进程树；超时显示失败，用户取消显示已取消。

## 识别、翻译和配置

- CLI 仅读配置快照，不调用 `Config.save()`。损坏配置明确失败，不输出密钥或原始认证错误。
- 使用西瓜翻译选中的本地 ASR，默认 SenseVoice。全局云 ASR 不改变本次本地识别策略。缺模型或 ONNX 初始化失败不得自动回退其他模型、FunASR、PyTorch 或网络下载。
- 冻结资源从安装目录和明确的本地模型位置查找；不依赖 cwd 或开发源码。离线 tokenizer 使用 `local_files_only=True`。
- 翻译默认关闭。启用后，`local_nmt` 使用本地模型；`cloud/custom/free` 需要本次显式联网许可；`none` 不创建翻译器。
- FFmpeg stderr 持续排空，正常结束检查退出码，严格模式设置 `-xerror` 并拒绝错误诊断，保留跨块 PCM 余数；异常/取消关闭并等待进程。无音轨、残缺采样、识别异常及有语音却无结果不能伪报成功。
- 有效静音成功返回空结果；逐句翻译失败保留原文并告警。最终整理后的 cues 才通过协议发布，EXE 不写视频旁 SRT。

## LiveRec 安装与界面

- `subtitleExecutablePath` 是本机字段，不跨设备导出或导入覆盖。旧 `subtitleProjectPath` 只作为安装发现线索，旧 `subtitlePythonPath` 保持反序列化兼容但不执行。
- 显式 EXE 无效时明确提示。自动发现检查 `LIVEREC_TRANSLATOR_EXE`、旧目录、有限默认位置，不递归扫描大型便携包。严格模型发现只检查所选模型目录及其解压子目录，不扫描同架构兄弟模型。
- 连接状态区分检测中、未找到、不支持接口、缺依赖、就绪和失败。哈希、探测与进程等待均在 IO 线程。
- “识别与翻译”显示真实检测版本、状态、打开应用、电脑版下载、重新检测和模型入口；高级设置提供 EXE 路径、浏览、应用和自动查找。
- “字幕生成”保留分段自动生成、语言、双语和联网授权；“字幕导出”提供无字幕、软字幕和烧录。
- 保留现有西瓜图标、桌面黑白主题及组件。手机版只作交互参考，版本号和下载地址不能直接照搬。

## 字幕与媒体生命周期

- 自动分段和手动生成统一使用 `MonitorConfig.subtitleOptions()` 的不可变快照与 `SubtitleBridge.recognize()`。
- 独立单 worker，队列容量 8，队满不阻塞录制；同目标互斥且拒绝重复整场任务。
- 会话 `subtitles.jsonl` 使用毫秒相对整场的 `s/e/x/y`；每段完成原子合并并发布 `session.srt`。单视频生成同名 `.srt`，双语原文在上。
- 失败、取消与空结果保留已有字幕；录制成功不受字幕失败影响。
- 转封装先等待本场任务，再持有同场媒体锁；清理器排除字幕活动目录。
- 录制收尾有限等待，剩余字幕后台继续；退出取消未完成任务，不承诺脱离应用继续或自动补跑。
- 播放器、剪辑时间映射、MP4 mov_text 与烧录、同名 sidecar 延续现有产物契约。

## 验证与交付边界

- Python：真实 main 的无 GUI 分发、静态资源检测、本地策略、损坏配置、最终事件、解码失败/取消和模型页入口；全量 unittest 使用隔离用户目录及禁外网测试启动器。
- Kotlin：独立 JVM 子进程夹具覆盖 UTF-8 分块、缺终态、超时、取消、严格协议；配置迁移、队列与存储回归无需翻译源码环境。
- UI：离屏场景验证黑白主题、连接状态、按钮回调、路径应用、窄窗口和长路径；不移动或点击系统物理鼠标。
- 真 EXE：从随机 cwd 和中文路径，以限制后的 PATH 和空测试配置运行合成语音、静音、坏输入及取消，检查残留子进程。
- LiveRec 端到端：真正执行独立 EXE，验证手动 SRT、分段偏移，以及失败/静音/取消保留旧字幕。
- 独立构建两个产物，检查 JAR 完整性和移除的 Python 资源；不覆盖运行中的软件，不调用清空正式 dist/build 的脚本。
- 不使用用户真实录制、不发真实云模型请求、不修改 Android、不自动提交或推送。长时实际录制和在线翻译质量单独注明未验。


## 2026-11-18：录制端独立模型配置

用户要求读取西瓜翻译当前模型设置作为起点，允许在录制端单独更改。采用 `follow` / `override`：打开对话框只读安全快照；“复制当前设置到录制端”填入草稿；“保存覆盖”只写 LiveRec；“恢复跟随西瓜翻译”清空覆盖。不写回翻译端，不复制 API Key。

- 保留事件 `protocol=1` 和严格标量 JSON 格式。能力事件增加 `job_overrides_version=1` 与 `model_settings_json` 字符串，内容为版本化的当前设置、ASR 和翻译模型目录。不存在扩展时保留旧任务调用，独立覆盖须明确提示升级。
- 配置覆盖字段包含 ASR id、翻译后端、翻译模型、自定义地址、翻译源语言、目标语言和风格。现有 `subtitleLanguage` 仍单独控制 ASR；`subtitleTranslate`、`subtitleAllowNetwork` 为任务翻译授权。
- `--job-config <absolute-file>` 只包含 `schema_version=1` 和非密钥白名单字段。CLI 使用 `dataclasses.replace` 内存应用；禁止密钥字段、云 ASR 和未知本地模型。任务配置不能与视频、事件、取消文件重合。
- 自定义地址不允许嵌入用户凭据、查询参数或片段。翻译端已有此类地址会隐藏，任务不传地址字段而由 EXE 自己读取。密钥与自定义本地模型路径始终由翻译端持有；更改 ASR id 时清空当前任务的原自定义模型目录，避免匹配同架构的另一模型。
- 每场录制在开录时异步准备一次不可变配置快照，分段使用同一快照。准备错误在字幕队列中报告，视频录制继续。手动任务同样调用 `prepareSubtitleOptions`。已开始的任务不跟随之后的 UI 编辑。
- 模型目录只检查文件，不联网、不初始化推理。`available` 对在线模型表示已配置的建议项，不代表服务可达。缺少所选本地 ASR/NMT 明确失败，不静默换模型。
- 桌面 UI 支持复制、取消、保存、恢复跟随；API Key 在西瓜翻译管理。新窗口与原黑白主题一致，保持西瓜图标，内容滚动且底部操作保持可见。

验证证据位于 `.superpowers/sdd/tingly-roaming-thompson/`。产物独立构建，没有替换当前安装或运行包。测试使用隔离配置、合成视频和本地模型；真实云服务质量与长时录制不在本轮实测范围。

审查补强：模型编辑器打开时重新探测当前快照。模型目录包含各后端保存的选择与本地模型支持语言；切换后端时使用该后端保存的模型，未知语言组合在 UI 和 CLI 都被拒绝。自定义地址仅接受常见 API 路径，特殊路径仍由翻译端读取；有密钥时禁止覆盖为另一地址，避免误用原服务凭据。Windows 临时目录在进程退出后有限重试清理，不能静默遗留任务配置。
