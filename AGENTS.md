# AGENTS.md — 西瓜录制 (LiveRec Desktop) 架构与双端协同铁律

> **致接手本项目的 AI / 开发者：**
> 本项目是位于 `E:\AI！` 的 **LiveRec (西瓜录制) PC 桌面端**，与 `E:\AI\record`（Android 移动端）保持 **100% 协议契约对齐与功能对齐**。
> 本文件记录桌面端核心架构、避坑铁律，以及与移动端 AI（`E:\AI\record\AGENTS.md`）达成的跨平台工程共识。

---

## 1. 双端 AI 架构对话与协同共识 (E:\AI ↔ E:\AI！)

移动端项目 AI 提出了核心灵魂：**「纯粹、无声、可靠（7x24 无人值守）」**。桌面端全面继承并发展了这一哲学：

### A. 继承移动端的四大录制铁律（必须严格执行）
1. **GOP 严格对齐**：视频切段（Segment Cut）**绝不允许在 Non-IDR 帧截断**。必须在视频关键帧（SPS/PPS/IDR）处切割，否则外部播放器与内嵌解码器快进必花屏；
2. **时间戳严格归零 (`dts = 0`)**：分段首帧的 DTS/PTS 必须重新对齐归零，消除长时间跨段录制导致的累计时间戳跳变或播放器卡死；
3. **弹幕与录制管道彻底解耦**：弹幕走独立的 WebSocket/TCP 协议，以 `.jsonl` 持续轻量追加落盘，分段收尾时生成 `.ass` 与 `.xml`；录制异常不中断弹幕，弹幕连接抖动不影响视频落盘；
4. **落盘原子性与 `fsync` 护盾**：写入时一律使用 `.part` 临时后缀，定期 `fd.sync()`；正常闭合或异常中断恢复时才重命名为正式分段，绝不产生不可读的破损死文件。

### B. 桌面端对移动端生态的反哺与创新
1. **外部专业播放器联动**：自动探测 Windows 本地 PotPlayer、VLC、mpv，并通过启动参数自动挂载同期 `.ass` 弹幕文件；
2. **Skia 分钟级高能弹幕密度波形图**：在 Compose Desktop 中毫秒级光栅化弹幕密度直方图，一键点击波峰直达直播高潮片段；
3. **FFmpeg 零重编码无损瞬时切片**：基于关键帧索引与时间范围，0 秒导出 `.mp4` 精彩切片；
4. **跨端配置无缝互通 (`ConfigTransfer.kt`)**：双端采用严格统一的 JSON 格式（`kind="liverec-config"`, `version=1`），实现主播配置、清晰度偏好与分段策略在手机与 PC 之间一键同步。

### C. 与「西瓜翻译」（`E:\翻译`）的联动

桌面端实际启动电脑版 `LiveTranslator.exe` 的无界面字幕命令。模型、VAD、解码和翻译由西瓜翻译提供，LiveRec 负责队列、进度和字幕落盘。

```
LiveRec → LiveTranslator.exe --liverec-cli recognize
        → FFmpeg → 本地 ONNX VAD / ASR → 可选翻译 → JSONL 事件 → SRT
```

- `translate/TranslatorInstallation.kt` 发现 EXE，先验证同目录 `liverec-cli.json` 的协议和 EXE SHA-256，再运行 `capabilities`。旧 EXE 不自动执行未知参数；缺少标记提示升级。
- `translate/SubtitleBridge.kt` 使用独立临时事件文件，不依赖 windowed EXE 的 stdout。`SubtitleCliProtocol.kt` 校验 request ID、序号、版本、构建标识、最终 cue 和唯一终态。
- `subtitleExecutablePath` 仅保存到本机配置，不参与跨设备导入导出。旧源码目录仅作为发现线索，旧 Python 字段可读取但不执行；JAR 不再包含 Python 桥接脚本。
- `capabilities` 的 `job_overrides_version=1` 和 `model_settings_json` 字符串提供安全设置/模型目录，保持事件协议 v1 标量格式。LiveRec 通过临时 `--job-config` 传递覆盖，任务结束删除。
- 每场录制异步探测一次并冻结模型设置，探测失败仅使字幕失败，不能阻塞录制；手动任务使用相同快照计算。跟随模式下新任务刷新翻译端当前设置，覆盖模式保持本地选择。
- 默认仅本地识别。CLI 使用配置快照而不写回翻译软件配置；启用联网翻译必须同时有 `subtitleTranslate` 和 `subtitleAllowNetwork`。LiveRec 不读取翻译软件密钥。
- 模型缺失、初始化或解码失败明确报错，不下载模型、不回退云 ASR。翻译逐句失败保留原文并告警。
- 取消先写任务取消文件，有限等待后结束本任务进程树；失败、取消和有效静音都保留已有字幕。
- 设置页参考手机版的识别与翻译、字幕生成、字幕导出三部分。版本来自匹配的 EXE 握手；下载入口使用电脑版 Releases；模型按钮打开 LiveRec 独立设置对话框，读取翻译端当前配置后可复制并保存录制端覆盖；“打开西瓜翻译”保留独立入口。
- `burn_subtitles` 继续使用 `cwd=work_dir` 和相对路径，避免 Windows 盘符冒号破坏 FFmpeg 滤镜语法。

跨端对齐的是字幕产物（同名 `.srt`，双语原文在上、译文在下），进程协议各自独立。

### D. 录制期自动字幕与 AI 爆点分析

**录制期自动字幕**（`translate/SubtitleService.kt`）：

- `FlvRecorder.onSegmentClosed` 在分段封口后入队。单 worker、容量 8，队列满不阻塞录制。
- 每段完成后原子合并 `subtitles.jsonl`（`s/e/x/y`）并重新发布 `session.srt`，不是只在整场结束时写 SRT。
- 录制结束有限等待；后台剩余任务完成仍更新字幕。退出取消任务，下次可手动重新生成。
- 自动和手动任务共用 EXE 桥接、配置快照和同场媒体锁；转封装先等本场字幕任务排空，避免删掉正在识别的输入。

**AI 爆点分析**（`analysis/HighlightPrompt.kt` + `analysis/AiClient.kt`）：

- 本发布分支暂不开放 AI 爆点，入口和专用模型设置显示“敬请期待”；`AiHighlightsAvailability` 集中关闭公开操作，核心实现及旧配置/结果保留。完整功能开发分支为 `fix/library-empty-selection`，不把发布占位反向合并为开发功能删除。

- 弹幕与字幕先按**分钟聚合**成摘要（`buildTimelineDigest`）再喂给模型，
  不直接丢原始 JSONL——一场 3 小时直播有几万条弹幕，超上下窗。
- 超预算时**优先保留弹幕峰值分钟**（`continue` 跳过而不是 `break`）。
- 时间戳渲染成 `[50:00]` 而非 `[00:50]`：后者会让模型把第 50 分钟当成开头。
- 结果存 `highlights.json`，与移动端共用同一契约。

**两个 Windows 特有的坑**：
1. **windowed EXE 没有可靠 stdout**。使用显式 UTF-8 JSONL 事件文件，每条换行并刷新；接收端保留跨读取块的字节，拒绝截断末行和非法 UTF-8。
2. **`SessionMeta` 的分段时长要用 `maxOutputTs` 差值**，不能用 `SegmentWriter.durationMillis()`——
   后者每段丢一个帧间隔，累计下来字幕与弹幕会逐渐错位。

---

## 2. 编译构建环境与工具链

**这台机器没有全局 JDK 与全局 Android SDK，使用便携工具链：**
- JDK 21 绝对路径：`E:\AI\toolchain\jdk`
- Gradle 任务运行必须显式指定 `JAVA_HOME`：
  ```bash
  export JAVA_HOME="E:/AI/toolchain/jdk" && ./gradlew <tasks>
  ```
- 桌面打包产物：`app/build/compose/jars/LiveRecDesktop-windows-x64-1.0.0.jar`
- 常用维护批处理（根目录）：`启动西瓜录制.bat`、`打包编译.bat`、`运行调试.bat`。

---

## 3. 核心功能对齐矩阵

| 功能模块 | 移动端 (E:\AI\record) | 桌面端 (E:\AI！) | 对齐状态 |
| :--- | :--- | :--- | :--- |
| **支持平台** | B站、抖音、虎牙、斗鱼、快手 | B站、抖音、虎牙、斗鱼、快手、小红书、视频号/自定义流 | ✅ 桌面端全面覆盖主流七大平台 |
| **画质档位** | 原画、蓝光、超清、高清、自动 | 原画、蓝光、超清、高清、自动 | ✅ (`QUALITY_*`) |
| **分段控制** | 按时长分段 (0~180min) | 按时长分段 (0~180min) | ✅ (`SEGMENT_*`) |
| **弹幕格式** | ASS 字幕、B站 XML、JSONL 流式 | ASS 字幕、B站 XML、JSONL 流式 | ✅ (`DanmakuStore`) |
| **后处理** | FLV 转 MP4、MKV 软字幕、GPU 硬压制 | FFmpeg 无损转封装、软字幕、GPU 硬压制 | ✅ (`ConversionController`) |
| **播放器档位** | 倍速、长按极速、AB循环、书签导出、逐帧微调、水平镜像、90°旋转、局部放大、暗光护眼、暖光防蓝光、睡眠定时 | `PlaybackModel.kt` 完整移植 | ✅ 数值与文案一致 |
| **配置互通** | JSON 导入导出（含增量合并） | JSON 导入导出 (`ConfigTransfer.kt`) | ✅ 格式无缝兼容 |
| **剪辑专区** | 多项目剪辑器（Media3 Transformer） | 多项目剪辑器（FFmpeg filter_complex） | ⚠️ 功能对齐，引擎不同（见 §5） |
| **弹幕密度图** | 播放器进度条上方 + 剪辑时间线刻度尺下方，点波峰直达 | 播放器与剪辑时间线可下拉展开，点波峰直达 | ✅ 语义一致（分桶公式逐字对齐） |
| **录制期字幕** | 分段封口即用 sherpa-onnx 本地离线识别，收尾合并 `session.srt` | 分段封口即调西瓜翻译 EXE，每段更新 `session.srt` | ✅ 产物互通（桌面通过 EXE 调用本地识别） |
| **AI 爆点分析** | `analysis/` 分钟摘要 + OpenAI 兼容 API，`highlights.json` | 发布分支显示“敬请期待”；完整实现保留在 `fix/library-empty-selection` | ⚠️ 发布版暂不开放，开发分支保留原契约 |
| **播放字幕开关** | 播放器控制栏「字幕开 N / 字幕关」，无字幕时不出现 | 顶栏 CC 按钮，无字幕时不出现 | ✅ 行为一致 |

> **关于「100% 对齐」**：早期版本这张表每行都写着✅ 100%，但实际上平台接口、
> 解码器行为、导出引擎都不同，那个说法会让人以为“行为也一样”。现在只写对齐的**范围**，不再声称逐字等价。

---

## 4. 剪辑专区（桌面特有的实现细节）

移动端用 Media3 `Transformer`，桌面用 **FFmpeg `filter_complex`**：两边的
数据模型、时间线算术、导出计划、落盘不变量都是同一套（`editing/` 包几乎逐字移植），
**只有最后一步渲染不同**。

### 碰过的三个坑（都已修，不要重踩）

1. **直播 FLV 的容器和流都不带 `duration`**。ffprobe 报 `N/A`，`MediaProbe` 一度返回 0 秒
   —— 媒体库进度条、剪辑时间线、导出进度全都错。
   现在用 `ffprobe -count_packets` 数帧数再 ÷ fps 反推（一份 200 秒分段实测 0.2 秒返回）。
2. **输出名是 `xxx.mp4.tmp`，FFmpeg 只认最后一个扩展名**。`.tmp` 它不认识，于是
   报 `Unable to choose an output format` 并以 -22 退出 —— 表现出来就是「所有编码通道都没能产出可用的文件」。
   **必须在输出路径前显式加 `-f mp4`**。不能改成先写 `.mp4` 再改名：半成品会被 `listFilms()` 当成片列出来。
3. **`editing/` 必须是录制根目录的兄弟目录**。放进去的话，`RecordingStorage.sessions()` 会把
   每个草稿当成一场假录制，`RecordingCleaner` 还会真的去删。

### 导出链路的形状

```
每个切片：-ss/-t 在 -i 之前（解复用级快进）；图片用 -loop 1 -framerate F -t D
无音轨的切片：另起一路 -f lavfi -i anullsrc=...（concat=a=1 要求每路都有声音）
每路：scale+pad+setsar=1+fps+format=yuv420p+setpts=PTS-STARTPTS
声音：aresample=48000+aformat=fltp/stereo+apad+atrim+asetpts=PTS-STARTPTS
汇总：concat=n=N:v=1:a=1 → -map [vout] -map [aout] → -f mp4 → 编码器参数
```

画布取面积最大的视频切片、宽高**向下取偶**（奇数会让 yuv420p/NVENC 失败），
fps 夹在 `[24,60]`。硬件编码器失败时自动回退 CPU（`libx264`）。

---

## 5. UI/UX 现代化规范指南

1. **色彩与材质**：
   - 统一采用 `Theme.kt` 中定义的 `StatusColors` 语义颜色（禁止在 Screen 中硬编码十六进制色值）；
   - 活跃录制状态必须附带动态呼吸动效（`PulsingIndicator`），提供大盘科技感与直观监控反馈；
2. **排版防抖**：
   - 动态变动的数值（码率、秒表时长 `01:23:45`、写入速度 `MB/s`、存储大小）必须声明 `fontFeatureSettings = "tnum"` 等宽数字；
3. **桌面端人体工学**：
   - 所有纯图标按钮必须配备 `TooltipBox` 鼠标悬浮说明；
   - 关键实体卡片（主播卡片、录像卡片）支持右键菜单（`ContextMenuArea`）快速发起动作；
   - 窗口必须设置最小安全尺寸（980x640），避免多列卡片挤压。
