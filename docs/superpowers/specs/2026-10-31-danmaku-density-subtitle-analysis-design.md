# 弹幕密度可视化 + 录制期自动字幕 + AI 爆点分析 设计

日期：2026-10-31
范围：**仅桌面端**（`E:\AI！`）。手机端 `E:\AI\record` 本轮不动，接口预留。

## 意图

用户的原话是：一场两三小时的录播，每次都要自己完整看一遍才能找出想切片的那几分钟。
三个需求是同一条链路上的三段：

1. **看见**——弹幕在哪儿密集，一眼看到，不用翻列表；
2. **听懂**——录制过程中就把字幕识别出来，录完即有；
3. **判断**——把字幕和弹幕一起交给模型，直接给出「哪几分钟是爆点、建议切哪几段」。

第 3 步依赖第 1、2 步的数据，所以顺序不能反。

## 目标

- 播放器与剪辑时间线上各有一个可展开的弹幕密度条，点击波峰直接跳转/定位。
- 录制中每完成一个分段就自动识别该段字幕，**不阻塞录制**，长场次不必等整场结束。
- 复用本机「西瓜翻译」的识别能力（SenseVoice 本地模型 / Whisper 兼容接口），不重复造轮子。
- 用字幕 + 弹幕密度调用 OpenAI 兼容 LLM，产出带理由的切片建议，一键加入剪辑时间线。

## 非目标

- 不做实时流式字幕（逐字打字机效果）。分段级增量已满足「快点」的要求。
- 不引入新的 ASR 引擎或模型，只用翻译器已有的三种。
- 不做多轨剪辑、不做自动成片渲染；AI 只给建议，落地仍由用户确认。
- 手机端本轮不实现，但配置字段与 JSON 产物格式需保持可扩展。

## 约束（来自现有工程事实）

1. **不得修改用户的全局翻译配置** `%APPDATA%\live-translator\config.json`。引擎选择只作为本次子进程的参数传入。
2. **必须用 `E:\翻译\build_venv\Scripts\python.exe`**，子进程必须带 `-u`。
3. 分段首帧 DTS 已归零，分段之间**无时间空隙**，因此整场时间 = 各分段时长累加。
   弹幕 `t` 字段就是整场视频时间轴，可直接与分段时长累加对齐。
4. 剪辑时间线的 `ClipRange` 基准是**整场录制起点**，所以弹幕时间到项目时间的映射是
   `projectOffset + (t - range.startMillis)`，不需要额外索引。
5. 空闲时 0% CPU：密度条只在有数据且展开时绘制，不做无限动画。
6. 设置项新增走既有四步：`MonitorConfig` 加字段 → `encodeConfig` → `decodeConfig` 用 `opt*` 兜底 → UI 读写。
7. API Key 存 `credentials.json`，**不进** `monitor.json`，避免配置导出泄露。

## 设计

### 一、弹幕密度（看见）

**纯函数层** `danmaku/DanmakuDensity.kt`：

```kotlin
data class DensityBucket(val startMillis: Long, val endMillis: Long, val count: Int, val ratio: Float)

fun bucketsOf(
    timestamps: List<Long>,      // 已排序或未排序均可
    totalMillis: Long,
    targetBucketCount: Int,      // 由视口宽度与缩放决定
    maxBuckets: Int = 600,
): List<DensityBucket>
```

- 桶宽自适应：`bucketMillis = max(1000, totalMillis / targetBucketCount)`，再按 `maxBuckets` 兜底。
- `ratio` 以最大桶为 1.0；全零时返回空列表（不画一条平线冒充有数据）。
- 与 `DanmakuInspectorDialog` 现有「按分钟固定分桶、上限 120」逻辑**解耦**，对话框改为调用该函数，
  消除重复实现。

**组件层** `ui/components/DanmakuDensityStrip.kt`：

- `Canvas` 绘制竖条，高度 = `ratio`，颜色走 `AppleColors`，峰值（`ratio >= 0.75`）用强调色。
- 交互：鼠标悬停显示「HH:mm · N 条」；单击回调 `onSeek(millis)`；当前播放位置画一条竖线。
- 参数：`buckets`、`playheadMillis`、`onSeek`、`modifier`、`height`。无数据时整体 `Spacer` 高度归零。

**接入点一：播放器** `ui/player/PlayerScreen.kt`

- 底部控制栏第二行新增「弹幕密度」开关按钮（仅当本场有弹幕时出现）。
- 展开后在 `PlayerSeekBar` **上方**插入密度条，高度 44dp，与进度条同宽同坐标系。
- 点击 → `controller.seekTo(millis)`。
- **必须**把 `densityOpen` 加入自动隐藏控制栏的判断（现有 `!settingsOpen && !speedMenuOpen && !bookmarkMenuOpen`），
  否则鼠标移上去控制栏会消失。

**接入点二：剪辑时间线** `ui/editing/TimelineView.kt`

- 在 `TimeRuler` 与 76dp 轨道之间插入 28dp 密度条，位于同一个 `horizontalScroll` 的 `Column(contentWidth)` 内，
  因此天然跟随缩放与滚动。
- 数据：按 `segments` 顺序遍历，对每个 `ClipSegment.Video`：
  - `source.kind == SESSION` → 读取该场次 `danmaku.jsonl`（带缓存，按文件 lastModified 失效）；
  - `source.kind == FILE` → 跳过（外部素材没有弹幕）。
  - 把落在 `[range.startMillis, range.endMillis]` 内的弹幕映射到项目时间，再统一分桶。
- 点击 → 移动播放头到该时间（复用现有 `onSeek`）。

### 二、录制期自动字幕（听懂）

**分段索引** `recorder/SegmentIndex.kt`

`FlvRecorder.closeSegment()` 成功收尾时追加一行到 `segments.json`：

```json
{"name":"seg_000.flv","startMillis":0,"durationMillis":1800000}
```

`startMillis` 为该段在整场时间轴上的起点（前序段时长累加）。
`durationMillis` **取 `SegmentWriter.durationMillis()` 的实测值**（就是日志里“分段收尾 … 1234s”那个数），
不用 `end-start` 壁钟差，因为异常重连、丢帧会让壁钟偏大。这是字幕偏移与密度对齐的
**唯一事实来源**，避免每次重新 ffprobe。

**桥接扩展** `app/src/main/resources/subtitle_bridge.py`

新增参数（全部为本次调用覆盖，不写回全局配置）：

| 参数 | 作用 |
| --- | --- |
| `--asr-engine <local_sensevoice\|generic_openai>` | 覆盖本次识别引擎 |
| `--asr-only` | 只识别不翻译，跳过 `Translator` 初始化，显著提速 |
| `--out <path>` | 指定 SRT 落点，默认仍是视频同名 `.srt` |

`--asr-only` 时 `translate` 传 `None`，`Segment.translation` 为空串。

> **审查后更正**：翻译器的 `Transcriber` 只有 `sherpa_onnx` 与 `funasr` 两种**本地**引擎，
> 没有任何云端分支。Whisper 在 `speech/generic_openai_asr.py`，但那个类只有流式
> `accept_pcm()`。幸好 `/audio/transcriptions` 本身是同步 HTTP 接口，因此在 `speech/` 下新增约 30 行的
> `sync_transcribe(pcm, sample_rate, cfg)` 封装（复用 `pcm16le_to_wav_bytes` 与 `is_hallucinated_noise`）即可。
> **阿里 `aliyun_fun_asr` 不做**：WebSocket 实时循环改造成批处理代价过大，且你已表示不需要实时。

**Kotlin 侧** `translate/SubtitleBridge.kt`

- `Outcome` 增加 `cues: List<CueData>`（`startMs/endMs/source/translation`），由现有的 `segment` 事件累积。
  当前代码只计数、丢弃内容，改为保留。
- 新增 `runSegment(video, engine, asrOnly, outFile): Outcome` 便捷入口。

**队列服务** `translate/AutoSubtitleService.kt`

- 单例，内部 `Channel<SegmentJob>` + 单工作协程（**并发 1**，避免多个 SenseVoice 抢 CPU 拖慢录制）。
- `onSegmentClosed(sessionDir, segmentFile, startMillis)` 入队；录制器收尾后调用。
- 每个任务：
  1. 调 `SubtitleBridge.runSegment(..., asrOnly = !translate)`；
  2. 拿到 cues，把 `startMs/endMs` 各加 `startMillis`；
  3. 追加写入 `sessionDir/subtitles.jsonl`（一行一条，与弹幕 JSONL 同构，抗截断）。
- 会话结束时（`RecordingController` 的 `finally` 块）：
  - 等待队列清空（带超时，避免卡住退出）；
  - 把 `subtitles.jsonl` 合并生成 `session.srt`（用翻译器同款格式，双语时原文在上、译文在下）。
- 失败策略：单个分段失败只记日志并继续，不影响录制，不影响其他分段。
- 开关：`MonitorConfig.autoSubtitle`（默认 **false**，因为 CPU 成本明显，由用户显式打开）。

**配置新增**

| 字段 | 默认 | 说明 |
| --- | --- | --- |
| `autoSubtitle` | `false` | 录制时自动识别 |
| `subtitleEngine` | `"local_sensevoice"` | `local_sensevoice` / `generic_openai`（Whisper） |
| `subtitleTranslate` | `false` | 识别后是否顺带翻译（关掉更快） |

> **双语开关与翻译配置的关系（用户已定）**：`subtitleTranslate=true` 但翻译引擎未配置（无 Key / 无网络）时，
> **不报错、不中断**，识别结果仍以**单语原文**写入，并在日志与 UI 提示一句
> 「未配置翻译，已输出原文字幕」。SRT 不出现空的第二行。
| `subtitleSourceLanguage` | `""` | 空 = 用翻译器配置 |

### 三、AI 爆点与切片建议（判断）

**客户端** `analysis/AiClient.kt`

- 用现有 OkHttp，POST `{baseUrl}/chat/completions`，标准 OpenAI 兼容体。
- 配置：`aiBaseUrl`（默认 `https://api.deepseek.com/v1`）、`aiModel`（默认 `deepseek-chat`）、
  `aiApiKey`（存 `credentials.json`）。
- 超时 60s，失败返回明确错误文案，不静默。

**纯函数层** `analysis/HighlightPrompt.kt`

- `buildTimelineDigest(subtitles, densityBuckets, topDanmaku, maxChars)` → 紧凑文本：
  - 按分钟聚合：`[12:00-13:00] 弹幕 320 条 | 字幕：……`
  - 字幕过长时按 token 预算截断，优先保留弹幕峰值分钟。
- `parseHighlights(json): List<HighlightSuggestion>`，容错解析（模型可能包 ```json 围栏）。

```kotlin
data class HighlightSuggestion(
    val startMillis: Long,
    val endMillis: Long,
    val title: String,
    val reason: String,
    val score: Int,      // 0-100
)
```

**产物** `sessionDir/highlights.json`

```json
{"version":1,"model":"deepseek-chat","createdAtMillis":0,"items":[...]}
```

有缓存则直接读，除非用户点「重新分析」。

**UI** `ui/components/HighlightPanel.kt`

- 播放器右侧抽屉（复用 `PlayerSettingsSheet` 的形态）或剪辑页右侧属性区新增一个 Tab。
- 列表项：时间范围、标题、理由、评分条、两个按钮「试看」「加入剪辑」。
- 「加入剪辑」在剪辑页直接把 `ClipSegment.Video(source=session, range=[start,end])` 追加到时间线并落盘。
- 播放页只提供「试看」（seek 到起点）。

**入口按钮**：播放器顶部栏与剪辑页工具条各一个「AI 分析」按钮；未配置 Key 时点击打开设置说明。

**没有字幕时的降级（用户已定）**：AI 分析**不要求字幕**。没有 `subtitles.jsonl` 时，digest 只用
弹幕密度 + 高频弹幕文本 + 房间标题，并在提示词里明确告知模型「无字幕，仅凭弹幕判断」。
按钮始终可用，只是结果里会标注「依据：仅弹幕」。这样老录像和未开自动字幕的场次也能用。

## 数据流

```
录制中 ──closeSegment──┬─→ segments.json（段索引）
                       └─→ AutoSubtitleService ──→ 翻译器子进程 ──→ subtitles.jsonl
录制结束 ──→ 合并 subtitles.jsonl ──→ session.srt
播放/剪辑 ──→ danmaku.jsonl + segments.json ──→ DanmakuDensity ──→ 密度条
AI 分析 ──→ subtitles.jsonl + danmaku 密度 + 高频弹幕 ──→ LLM ──→ highlights.json ──→ 建议列表
```

## 失败与降级

| 场景 | 行为 |
| --- | --- |
| 翻译器目录不存在 | 自动字幕开关置灰并提示路径；不影响录制 |
| 单个分段识别失败 | 记日志，跳过该段，继续下一段 |
| 弹幕文件不存在 | 密度条不显示（不留空白占位） |
| AI 未配 Key | 「AI 分析」按钮点击后打开配置引导，不发请求 |
| AI 返回非法 JSON | 展示原始文本 + 明确错误，不崩溃 |
| 会话结束队列未清空 | 最多等 30 秒，之后用已完成部分生成 SRT |

## 测试

纯函数全部单测，不依赖网络与真实模型：

- `DanmakuDensityTest`：空输入、单桶、峰值归一化、超长场次封顶、乱序时间戳。
- `SegmentIndexTest`：累加起点正确、损坏行跳过。
- `AutoSubtitleOffsetTest`：分段 cues 加偏移后与整场时间对齐。
- `HighlightPromptTest`：digest 截断、围栏 JSON 解析、缺字段兜底。
- `ConfigCodecTest` 扩展：新字段编解码 + 老配置缺字段时取默认值。

集成测试沿用现有 `SubtitleBridgeLiveTest` 的方式，**不新增**默认跑的联网测试。

## 计划期发现的事实（审查后补充）

- **播放器目前没有字幕显示能力**。`PlayerScreen` 的 `subtitle` 参数是标题副文本（`PlayerScreen.kt:131,433`），
  不是字幕轨。所以 `session.srt` 生成后需要**新建**一层载入与渲染（可参考现有 `DanmakuOverlay` 的定时策略）。
  这是本轮新增工作量，不是现有能力。
- **字幕显示必须可开关（用户已定）**。播放器底部控制栏新增「字幕」开关，默认**开**（有字幕文件时），
  点击可隐藏。状态与弹幕开关并列、互不影响。无字幕文件时该按钮不出现。
  字幕渲染层：底部居中、半透明描边保证亮背景可读，与弹幕叠加层错开（字幕贴底，弹幕走 `danmakuInset` 上方）。
- `session.srt` 落在**会话根目录**（与 `session.mp4` / `seg_00N.flv` 同级）。播放器已知 `sessionDir`，
  按根目录查找即可，不需要绑定到具体分段文件。
- `segments.json` 改为**写进现有 `session.json` 的 `segments` 数组**，不另建文件。
  `SessionMeta` 本就是会话事实来源，而 `FlvRecorder` 不知道 `sessionDir` 元数据路径，
  改为录制器回调、由 `RecordingController` 持久化。
- 分段起点用 **`maxOutputTs` 差值**累加，不用 `durationMillis()`（它是 last-first，每段会丢一个帧间隔，
  长场次会逐渐漂移）。
- 密度条展开时需同步调整 `danmakuInset`（`PlayerScreen.kt:277`），否则弹幕会叠在密度条上。

## 风险

1. **SenseVoice 在 CPU 上的吞吐**。30 分钟分段可能需要数分钟。缓解：并发固定为 1、
   只识别不翻译、队列可随时关闭。实测后再决定是否需要降采样或跳段。
2. **剪辑页多来源弹幕读取**。长场次 `danmaku.jsonl` 可达数十万行。缓解：按文件指纹缓存
   解析结果，只在展开密度条时读取。
3. **LLM 输出不稳定**。缓解：严格 JSON 契约 + 容错解析 + 原始文本兜底展示。
