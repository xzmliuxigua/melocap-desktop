<div align="center">

<img src="docs/assets/melocap-logo.svg" alt="MeloCap 西瓜录制 Logo" width="88" height="88" />

# 西瓜录制 · MeloCap Desktop

**面向 Windows 的多平台 7×24 直播自动录制、多画面导播监控室、即时回放、双模式弹幕与内置剪辑桌面端**

[![Release](https://img.shields.io/github/v/release/xzmliuxigua/melocap-desktop?label=Release&color=20B438)](https://github.com/xzmliuxigua/melocap-desktop/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/xzmliuxigua/melocap-desktop/total?label=Downloads&color=0078D6)](https://github.com/xzmliuxigua/melocap-desktop/releases)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Compose Desktop](https://img.shields.io/badge/Compose%20Desktop-1.7.0-4285F4?logo=jetpackcompose&logoColor=white)](https://www.jetbrains.com/lp/compose-multiplatform/)
[![Platform](https://img.shields.io/badge/Windows-x64-0078D6?logo=windows&logoColor=white)](#下载安装推荐)
[![Platforms](https://img.shields.io/badge/直播平台-9%20大主流平台-20B438)](#支持平台)
[![Languages](https://img.shields.io/badge/多语言-9%20国语言-FF453A)](#桌面端体验新手引导与性能架构)

[下载安装](#下载安装推荐) · [v2.0 亮点](#v20-核心亮点) · [界面预览](#界面预览) · [核心功能](#核心功能) · [支持平台](#支持平台) · [从源码构建](#从源码构建与发布) · [项目架构](#项目架构)

</div>

---

## 下载安装（推荐）

普通用户无需安装 Java 或 FFmpeg，直接下载 **Windows 单文件安装包**即可开箱即用：

> **[⬇ 前往 GitHub Releases 下载 v2.0 最新安装包（Windows x64）](https://github.com/xzmliuxigua/melocap-desktop/releases/latest)**

- **零依赖开箱即用**：安装包已随包内置 **Java 21 运行时**、**FFmpeg / ffprobe** 与 **`libmpv`**（多画面监控室 60fps 零拷贝播放核心，异常时自动回退 FFmpeg）。
- **自选安装路径**：安装向导支持自定义安装目录（如 `MeloCap-Setup-2.0-x64.exe`，兼容两段/三段版本号），升级或卸载不会删除 `.liverec` 配置与录制素材。
- **完整校验**：每次发布同步提供 `.sha256` 校验文件，下载后可用 PowerShell `Get-FileHash` 核对完整性。
- **软件内检查更新**：在应用「关于」页或启动后可自动检测 GitHub Releases 新版本（遇到共享 IP API 限流时自动回退免限流发布页接口）。

---

## v2.0 核心亮点

- **多画面导播监控室 & 独立副屏**：支持 6 种布局（1～9 路）、进程内 60fps 零拷贝 `libmpv` / NV12 GPU 着色器、单连接音画低延迟 Solo / 混听与实时 VU 电平、PGM 导播切主屏、高清抓拍、生态暂停、本地 FLV 直连中继、弹幕激增雷达与 25 秒断流自动补位。
- **多平台扫码登录中心 & 真原画解锁**：原生支持 B 站、抖音 / 小红书官方窗口扫码自动回传及虎牙 / 斗鱼 / 快手鉴权；全面解锁抖音 / 虎牙真原画、斗鱼登录原画、B 站 2K / 4K / 杜比高画质与小红书 / 快手最高码率选流。
- **口袋48 免登录录制 & B 站自动/手动投稿**：支持口袋48 成员 ID / 场次 ID / 分享链接 / 中文名免登录录制；新增 B 站纯 Kotlin UPOS 分片自动 / 手动投稿队列与防误删租约保护。
- **内置语音字幕升级 & 两层交互式新手引导**：升级本地离线 ASR / Ollama 6 套模型预设（01～06）、混合引擎分发、Windows 非 ASCII 路径修复与夸克网盘直链；新增 8 步总览引导 + 14 套（86 步）细节引导及零写盘示例播放器 / 剪辑实操演示。
- **录制、播放器与性能全面加固**：新增「跳过本场直播」、开机自启与自定义文件命名、虎牙 403 / 0 秒断流同轮自动切备用 CDN、SC 自由拖拽与 0px 贴边、无索引 FLV 二分关键帧直跳与剪辑音画并行起播、ZGC 内存封顶与 3 标签保活（Monitor / Library / Editing）。

---

## 界面预览

> 监控台、多画面导播监控室与设置页截图自动跟随你的 GitHub 深色 / 浅色主题切换。

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/monitor-dark.png" />
    <source media="(prefers-color-scheme: light)" srcset="docs/assets/monitor-light.png" />
    <img src="docs/assets/monitor-dark.png" alt="西瓜录制 v2.0 主播监控工作台（3D 发光晶透卡片）" width="100%" />
  </picture>
</p>

<details open>
<summary><b>多画面导播监控室与独立副屏（1+2 / 2×2 / 3×3 布局 · PGM 导播切流 · 60fps 零拷贝 libmpv · 实时弹幕与迷你卡片抽屉）</b></summary>
<br />
<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/multiview-dark.png" />
    <source media="(prefers-color-scheme: light)" srcset="docs/assets/multiview-light.png" />
    <img src="docs/assets/multiview-dark.png" alt="多画面导播监控室与右侧在播主播迷你卡片抽屉" width="100%" />
  </picture>
</p>
</details>

<details>
<summary><b>内置播放器与右侧真实头像聊天流（6 种出场动效 · 独立调参侧栏 · 不遮挡画面）</b></summary>
<br />
<p align="center">
  <img src="docs/assets/player-chat-sidebar.png" alt="内置播放器与右侧真实头像聊天流及独立调参侧栏" width="100%" />
</p>
</details>

<details>
<summary><b>剪辑工作台（剪口播 · 弹幕密度高能波形 · 礼物标记 · SuperChat）</b></summary>
<br />
<p align="center">
  <img src="docs/assets/clip-editor.png" alt="剪辑工作台" width="100%" />
</p>
</details>

<details>
<summary><b>录制调度与即时回放双模式设置（磁盘缓存 / 纯内存零写盘）</b></summary>
<br />
<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/settings-dark.png" />
    <source media="(prefers-color-scheme: light)" srcset="docs/assets/settings-light.png" />
    <img src="docs/assets/settings-dark.png" alt="系统设置与即时回放配置" width="100%" />
  </picture>
</p>
</details>

---

## 核心功能

### 1. 7×24 无损录制、不断流切段与智能调度
- **零重编码流式落盘**：原生解析 FLV Tag 与 HLS / TS / RTMP 管道，CPU 占用极低；所有分段严格在视频关键帧（IDR）处切割并归零单段时间戳（`dts = 0`），杜绝播放器拖动花屏或音画不同步。
- **不断流「手动立即切段」与防卡死加固**：直播录制期间随时一键触发切段（监控卡片、列表行、检视栏或右键菜单），即使设为「不切割」模式也生效；配备 35 秒 FFmpeg 管道看门狗与 15 秒切段超时释放，修复 30 分钟分段流顺序转封装与绿屏问题。
- **跳过本场直播、开机自启与自定义命名**：支持临时跳过当前场次不错过下播重开、Windows 开机自启以及自定义录制文件命名模板。
- **抗崩溃原子落盘与备用节点切换**：写入中使用 `.flv.part` 并每 5 秒 `fsync`，启动自动抢救异常残留；虎牙遇到 403 或 0 秒断流时同轮自动切换备用 CDN 并对故障节点短时冷却；轮询内置抖动分散、指数退避与限流熔断。

### 2. 多画面导播监控室与独立副屏
- **6 种导播布局与独立副屏**：支持 `1`、`1×2`、`1+2`、`2×2`、`1+5`、`3×3` 最多 9 路同屏及双击单格聚焦；可弹出独立副屏窗口（支持置顶、尺寸记忆、F11 真全屏与顶部自动显隐工具栏），主窗/副屏共享同一组解码器。
- **60fps 零拷贝 `libmpv` & NV12 GPU 着色器**：优先使用进程内 `libmpv` 播放核心与 NV12 显卡直绘（仅占 BGRA 37.5% 内存带宽），无库或异常时无缝回退 FFmpeg；支持本地 FLV 中继直连与全局 / 单格「适应 Fit / 铺满 Cover」。
- **单连接低延迟音频混音器**：单连接音画双管道实现 `<20ms` Solo 秒切、多格混听、滚轮音量调节与 0 重组实时 RMS VU 电平条。
- **导播台效率工具**：支持 PGM 主屏一键切换、拖拽换格、命名场景预设、高清截图复制剪贴板、生态暂停省流、弹幕激增雷达（自动高亮与聚焦），以及下播 25 秒自动补位其他在播主播。

### 3. 即时回放缓冲（Instant Replay）
- **双模式环形缓冲**：像行车记录仪一样后台循环暂存最近 **30 秒 ～ 20 分钟** 画面，支持 **磁盘缓存** 与 **纯内存（零写盘）** 两种模式，按需保存、不占多余硬盘。
- **三种实时抓拍方式**：支持一键回溯保存（默认全局热键 `Alt+F10`）、前瞻抓拍（保前 + 续录），以及每房间独立灵敏度的弹幕激增自动抓拍。

### 4. 双模式弹幕引擎、SC 自由调位与 B 站一键投稿
- **流式采集与多格式输出**：独立 WebSocket / TCP 管道持续追加 `.jsonl`，同步导出 `.ass` 软字幕与 B 站标准 `.xml`，完整保留普通弹幕、SuperChat、礼物 / 大航海与表情包。
- **传统滚动 / 右侧悬浮聊天流**：支持 B 站 / 斗鱼等真实发弹幕者头像、粉丝勋章、礼物与大航海卡片、顶部渐隐与 **6 种出场动效**；配备独立不遮挡调参侧栏、弹幕延迟补偿与刷屏去重。
- **SC 自由拖拽与 0px 贴边四端同步**：支持在播放器、剪辑预览与系统设置中直接鼠标拖拽移位、缩放与 0px 贴边，实时预览、导出与压制保持四端一致。
- **B 站自动 / 手动投稿**：支持保留完整扫码 Cookie 并通过纯 Kotlin UPOS 分片上传与自动重试，提供单并发后台投稿队列与 `UPLOAD` 防误删租约保护。

### 5. 内置播放器、剪辑工作台与内置语音字幕
- **专业级本地回放**：支持无索引 FLV 二分关键帧直跳、倍速、长按极速、A-B 循环、直播打点 / 书签、逐帧微调、镜像 / 旋转 / 局部放大、护眼模式、睡眠定时与 0 秒无损切片；也可自动探测 PotPlayer、VLC、mpv 挂载 `.ass` 弹幕。
- **多项目剪辑专区**：剪映式时间线编辑，支持剪辑预览音画并行同步起播、素材静默实时刷新、弹幕密度波形点击跳波峰、礼物高能标记、智能剪口播（去气口 / 去水词 / 关键词定位），以及 FFmpeg 硬件加速（NVENC / QSV / AMF）多段导出。
- **可卸载内置语音字幕框架**：应用内完成 16kHz 音频提取、本地引擎（`whisper-cli` / `sherpa-onnx`）或兼容 API 识别与可选双语翻译；内置 **6 套离线语音模型预设（01～06）** 与 Ollama 本地翻译预设、修复 Windows 非 ASCII 路径调用并接入夸克网盘资源直链；安装包不预装模型权重，设置页支持一键卸载并彻底释放空间与内存。

### 6. 桌面端体验、新手引导与性能架构
- **两层交互式新手引导**：首次启动自动弹出 8 步总览引导（老用户升级不打扰）；设置页「引导中心」内置 **14 套细节引导（共 86 步）**，支持关键词检索与零写盘内存示例录像 / 示例草稿，直接进入真实播放器与剪辑工作台高亮实操。
- **多平台扫码登录中心 & 焕新系统托盘**：统一管理 B 站、抖音、小红书等平台登录态（抖音 / 小红书支持官方窗口扫码自动回传），托盘菜单与实时状态全面焕新。
- **流畅度与内存封顶**：启用分代 ZGC 内存与缓存上限控制、`Monitor / Library / Editing` 3 标签保活、两段式 GPU 预热、Win32 原生平滑拖拽与防白闪拉伸，以及 3D 发光卡片和 UI 渲染器开关。
- **9 国语言全量覆盖与跨端互通**：内置简中、繁中、English、日本語、한국어、Español、Français、Deutsch、Русский；与移动端共用标准 JSON 协议互通配置，导出时自动剥离 API 密钥与私密凭据。

---

## 支持平台

| 平台 | 开播监控与录制 | 弹幕采集 | 特色支持 |
| :--- | :---: | :---: | :--- |
| **Bilibili（B 站）** | ✅ | ✅ WebSocket | 原生扫码登录、2K / 4K / 杜比高画质解锁、自动/手动投稿、表情包 / 礼物 / SC |
| **抖音（Douyin）** | ✅ | ✅ Protobuf | 官方窗口扫码自动回传、真原画 FLV / HLS 流解析、礼物与弹幕同步 |
| **虎牙（Huya）** | ✅ | ✅ Tars | 真原画解析、403 / 0 秒断流同轮自动切备用 CDN、网页回退与签流容错 |
| **斗鱼（Douyu）** | ✅ | ✅ TCP 8601 | 登录原画解锁、靓号房修复、纯算法算号链与长连接弹幕 |
| **快手（Kuaishou）** | ✅ | ✅ | Cookie / DID 双通道取流、最高码率选流 |
| **小红书（Xiaohongshu）** | ✅ | — | 官方窗口扫码自动回传、最高码率与真彩 HDR 等级解析 |
| **口袋48（Pocket48）** | ✅ | — | 免登录录制、成员 ID / 场次 ID / 分享链接 / 中文名解析、RTMP 管道拉流 |
| **视频号 / 自定义流** | ✅ | — | 内置网页与流资源嗅探抓取 |
| **猫耳 FM（MissEvan）** | ✅ | — | 纯音频直播流录制与不断流切段 |

---

## 从源码构建与发布

### 环境要求
- **操作系统**：Windows 10 / Windows 11 (x64)
- **JDK**：JDK 21（构建与开发调试需要）
- **FFmpeg & libmpv**（推荐）：FFmpeg 用于转封装、弹幕压制、即时回放与剪辑导出；`libmpv-2.dll` 用于多画面监控室进程内 60fps 零拷贝播放（缺失时自动回退 FFmpeg）。

### 常用命令

```powershell
# 1. 运行桌面端开发版
.\gradlew.bat :app:run

# 2. 运行单元测试套件
.\gradlew.bat :app:test

# 3. 打包独立 UberJar（输出至 app/build/compose/jars/）
.\gradlew.bat :app:packageUberJarForCurrentOS

# 4. 打包 Windows 单文件安装包（兼容两段/三段版本号，自动探测随包 FFmpeg 与 libmpv）
.\packaging\build-installer.ps1

# 5. 一键发布预演（校验版本、可选跑测试/打包、生成发布说明并预览 gh 命令）
.\packaging\publish-release.ps1 -DryRun
```

仓库根目录同时提供了开箱即用的 Windows 批处理脚本：
- `启动西瓜录制.bat`：后台启动独立桌面应用。
- `运行调试.bat`：带控制台窗口启动，便于查看实时拉流、切段与弹幕日志。
- `打包编译.bat`：快速编译并生成可运行 JAR。
- `打包安装包.bat`：调用 `packaging\build-installer.ps1` 构建单文件安装程序并输出校验文件。
- `打开 UI 体验.bat`：打开演示对比模式（默认暂停自动调度，避免影响正在运行的录制）。

> **说明**：
> - 主线发布版中「AI 爆点分析」入口目前为「敬请期待」状态，弹幕密度波形、直播打点、剪辑与语音字幕均可正常使用。
> - 独立 JAR 不内置 JVM；普通用户请直接从 [GitHub Releases](https://github.com/xzmliuxigua/melocap-desktop/releases/latest) 下载内置运行时的单文件安装包。
> - 打包脚本 `packaging/build-installer.ps1`、`packaging/publish-release.ps1` 与 `packaging/MeloCap.iss` 需保持 **UTF-8 with BOM** 编码，供 Windows PowerShell 5.1 与 Inno Setup 正确读取中文。

---

## 项目架构

```text
melocap-desktop/
├── app/
│   ├── src/main/kotlin/com/liverec/desktop/
│   │   ├── main.kt           # 程序入口、单实例文件锁、焕新系统托盘、全局热键与通知
│   │   ├── core/             # 版本常量、HTTP 客户端、日志脱敏、更新检查与 Win32 工具
│   │   ├── data/             # 配置模型、原子落盘、跨端导入导出、会话元数据与打点
│   │   ├── monitor/          # 串行轮询调度引擎、房间目录、跳过本场与状态管理
│   │   ├── platform/         # 9 大平台流解析、真原画选流与多平台扫码登录适配
│   │   ├── recorder/         # FLV/TS/RTMP 拉流、关键帧分段、不断流切段与崩溃抢救
│   │   ├── replay/           # 即时回放环形缓冲（内存/磁盘）、前瞻抓拍与弹幕激增检测
│   │   ├── multiview/        # 多画面监控室、进程内 libmpv 核心、音频混音器与场景预设
│   │   ├── danmaku/          # 实时弹幕采集、聊天流排版、SC 拖拽、ASS/XML 与 Skia 压制
│   │   ├── player/           # 媒体探测、FLV 二分直跳、ManagedSkiaFrame 与播放控制
│   │   ├── editing/          # 多项目剪辑时间线、素材解析、口播裁剪与 FFmpeg 导出管线
│   │   ├── export/           # 导出作品库与成品管理
│   │   ├── upload/           # B 站 UPOS 分片自动 / 手动投稿队列与防误删租约
│   │   ├── postprocess/      # 转码任务队列与 GPU 硬件编码器探测
│   │   ├── sniffer/          # 网页与直播流资源嗅探
│   │   ├── translate/        # 应用内可卸载语音识别、6 套离线模型预设与双语字幕框架
│   │   └── ui/               # Compose Desktop 界面、两层新手引导、9 国语言包与 3D 卡片
│   └── src/test/kotlin/      # 录制、多画面、弹幕、即时回放、剪辑、引导与 9 语 UI 测试
├── packaging/                # Windows 图标、Inno Setup 脚本与单文件安装包构建脚本
└── docs/                     # 展示资源（深浅主题自适应截图）与架构设计文档
```

---

## 致谢与合规声明

- 本项目仅供个人学习、技术研究与个人收藏备份使用，请遵守各直播平台用户协议与相关法律法规，尊重主播与版权方权益。
- 项目中随包内置的 FFmpeg 遵循其开源许可，详见 [packaging/FFmpeg-LICENSE.txt](packaging/FFmpeg-LICENSE.txt)；随包可选内置的 `libmpv` 遵循其开源许可（LGPL / GPL），详见随安装目录附带的 `libmpv-LICENSE.txt`。
