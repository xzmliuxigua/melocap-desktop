<div align="center">

<img src="docs/assets/melocap-logo.svg" alt="MeloCap 西瓜录制 Logo" width="88" height="88" />

# 西瓜录制 · MeloCap Desktop

**面向 Windows 的多平台直播自动录制、即时回放缓冲、双模式弹幕与内置剪辑桌面端**

[![Release](https://img.shields.io/github/v/release/xzmliuxigua/melocap-desktop?label=Release&color=20B438)](https://github.com/xzmliuxigua/melocap-desktop/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/xzmliuxigua/melocap-desktop/total?label=Downloads&color=0078D6)](https://github.com/xzmliuxigua/melocap-desktop/releases)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Compose Desktop](https://img.shields.io/badge/Compose%20Desktop-1.7.0-4285F4?logo=jetpackcompose&logoColor=white)](https://www.jetbrains.com/lp/compose-multiplatform/)
[![Platform](https://img.shields.io/badge/Windows-x64-0078D6?logo=windows&logoColor=white)](#下载安装推荐)
[![Platforms](https://img.shields.io/badge/直播平台-8%20大主流平台-20B438)](#支持平台)
[![Languages](https://img.shields.io/badge/多语言-9%20国语言-FF453A)](#桌面端体验)

[下载安装](#下载安装推荐) · [界面预览](#界面预览) · [核心功能](#核心功能) · [支持平台](#支持平台) · [从源码构建](#从源码构建与发布) · [项目架构](#项目架构)

</div>

---

## 下载安装（推荐）

普通用户无需安装 Java 或 FFmpeg，直接下载 **Windows 单文件安装包**即可开箱即用：

> **[⬇ 前往 GitHub Releases 下载最新安装包（Windows x64）](https://github.com/xzmliuxigua/melocap-desktop/releases/latest)**

- **零依赖开箱即用**：安装包已内置 **Java 21 运行时** 与 **FFmpeg / ffprobe**。
- **自选安装路径**：安装向导支持自定义安装目录（`MeloCap-Setup-x.y.z-x64.exe`），升级或卸载不会删除 `.liverec` 配置与录制素材。
- **完整校验**：每次发布同步提供 `.sha256` 校验文件，下载后可用 PowerShell `Get-FileHash` 核对完整性。
- **软件内检查更新**：在应用「关于」页或启动后可自动检测 GitHub Releases 新版本（遇到共享 IP API 限流时自动回退免限流发布页接口）。

---

## 界面预览

> 监控台与设置页截图自动跟随你的 GitHub 深色 / 浅色主题切换。

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/monitor-dark.png" />
    <source media="(prefers-color-scheme: light)" srcset="docs/assets/monitor-light.png" />
    <img src="docs/assets/monitor-dark.png" alt="西瓜录制 主播监控工作台（3D 发光晶透卡片）" width="100%" />
  </picture>
</p>

<details open>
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

### 1. 7×24 无损录制与不断流手动切段
- **零重编码流式落盘**：原生解析 FLV Tag 与 HLS/TS 管道，CPU 占用极低；所有分段严格在视频关键帧（IDR）处切割并归零单段时间戳（`dts = 0`），彻底杜绝播放器拖动花屏或音画不同步。
- **不断流「手动立即切段」**：直播完整录制期间随时一键触发切段（监控卡片、列表行、右侧检视栏或右键菜单），在下一个关键帧无损封口当前分段并无缝续录下一段；即便设为「不切割」模式也生效，落地后媒体库与剪辑器静默自动刷新，立即可播可剪。
- **抗崩溃原子落盘**：写入中的分段固定使用 `.flv.part` 后缀并每 5 秒 `fsync`，封口时原子重命名；启动自检自动抢救崩溃残留分段，并严格排除正在录制的目录防误伤。
- **防风控串行调度**：房间轮询内置抖动分散、指数退避与限流熔断保护，支持按主播拖拽自定义排序与单独覆盖策略。

### 2. 即时回放缓冲（Instant Replay）
- **双模式环形缓冲**：像行车记录仪一样后台循环暂存最近 **30 秒 ～ 20 分钟** 画面，支持 **磁盘缓存** 与 **纯内存（零写盘）** 两种模式，按需保存、不占多余硬盘。
- **三种实时抓拍方式**：
  - **一键回溯保存**：点卡片「保存回放」或按全局热键（默认 `Alt+F10`），秒级无损输出 `.mp4` 并自动归档同期弹幕。
  - **前瞻抓拍（续录）**：锁定前置回溯画面并继续向后录一段再自动封口。
  - **弹幕激增自动抓拍**：支持每个直播间独立开关与微调触发灵敏度，弹幕刷屏瞬间自动锁定高能片段并顺延收尾。

### 3. 双模式弹幕引擎与可视化调位
- **流式采集与多格式输出**：独立 WebSocket / TCP 管道持续追加 `.jsonl`（录制异常与弹幕互不牵连），支持自动导出 `.ass` 软字幕、B 站标准 `.xml`，完整保留普通弹幕、SuperChat、礼物/大航海与表情包。
- **传统滚动 / 右侧悬浮聊天流**：可按需切换顶部滚动弹幕或右侧悬浮聊天流（支持 **B 站 / 斗鱼等真实发弹幕者头像**、粉丝勋章、礼物与大航海卡片、顶部渐隐以及 **6 种出场动效**）；播放器右侧配备**独立不遮挡调参侧栏**，并支持在**播放器、剪辑预览与系统设置**中直接**鼠标拖拽移位、八手柄缩放**，压制与切片导出所见即所得。
- **弹幕延迟补偿与刷屏去重**：支持手动微调弹幕前后时间偏移，弹幕密度波形图实时联动。

### 4. 内置播放器、剪辑工作台与硬件加速后处理
- **专业级本地回放**：内置倍速、长按极速、A-B 循环、直播打点 / 书签跳转、逐帧微调、镜像 / 旋转 / 局部放大、护眼模式、睡眠定时与 0 秒无损切片；同时支持自动探测 PotPlayer、VLC、mpv 并挂载同期 `.ass` 弹幕。
- **多项目剪辑专区**：剪映式时间线编辑，支持素材静默实时刷新、弹幕密度波形点击跳波峰、礼物高能标记、智能剪口播（去气口 / 去水词 / 关键词定位），以及 FFmpeg `filter_complex` 多段无损/硬件加速导出。
- **FFmpeg 硬件加速队列**：支持 FLV 秒转 MP4（`faststart`）、MKV 软字幕封装及弹幕硬压制，自动探测 NVIDIA NVENC / Intel QSV / AMD AMF 硬件编码器，失败自动回退 CPU。
- **可卸载内置语音字幕框架**：应用内完成 16kHz 音频提取、本地引擎（`whisper-cli` / `sherpa-onnx`）或兼容 API 识别与可选双语翻译；安装包不预装模型权重，设置页支持一键卸载并彻底释放空间与内存。

### 5. 桌面端体验
- **9 国语言全量覆盖**：内置简体中文、繁体中文、English、日本語、한국어、Español、Français、Deutsch、Русский（含主界面、播放器、剪辑工作台、资源嗅探与系统设置）。
- **3D 发光晶透卡片 & 静置微动效**：自适应深浅双色主题，全站卡片与开播提醒弹窗配备 3D 晶透光晕与错峰呼吸微动效；动态数字采用等宽字体防抖，整体字号与对比度清晰易读。
- **Win32 原生平滑拖拽与流畅拉伸**：无边框标题栏走 Windows 原生拖拽并支持最大化向下拖出还原；四边拉伸采用物理像素锚定与动态降载，告别卡顿、白边闪烁与边缘漂移。
- **Windows 原生常驻与更新检查**：最小化至系统托盘、托盘实时状态提示、开播悬浮提醒、防休眠、单实例互斥锁，以及内置 GitHub Releases 自动检查更新（含免 API 限流兜底）。
- **跨端配置互通**：与移动端共用标准 JSON 协议导入导出主播与录制配置，导出时自动剥离 API 密钥与私密凭据。

---

## 支持平台

| 平台 | 开播监控与录制 | 弹幕采集 | 特色支持 |
| :--- | :---: | :---: | :--- |
| **Bilibili（B 站）** | ✅ | ✅ WebSocket | 原生二维码扫码登录、Wbi 签名、表情包 / 礼物 / 大航海 / SC |
| **抖音（Douyin）** | ✅ | ✅ Protobuf | FLV / HLS 原画流解析、礼物与弹幕同步 |
| **虎牙（Huya）** | ✅ | ✅ Tars | 纯算法签名算号、高清原画流提取 |
| **斗鱼（Douyu）** | ✅ | ✅ TCP 8601 | 纯算法算号链、长连接弹幕 |
| **快手（Kuaishou）** | ✅ | ✅ | Cookie / DID 双通道取流 |
| **小红书（Xiaohongshu）** | ✅ | — | 直播间解析与原画录制 |
| **视频号 / 自定义流** | ✅ | — | 内置网页与流资源嗅探抓取 |
| **猫耳 FM（MissEvan）** | ✅ | — | 纯音频直播流录制与不断流切段 |

---

## 从源码构建与发布

### 环境要求
- **操作系统**：Windows 10 / Windows 11 (x64)
- **JDK**：JDK 21（构建与开发调试需要）
- **FFmpeg**（推荐）：用于 MP4/MKV 转封装、弹幕压制、即时回放合成与剪辑导出，软件可自动探测系统 `PATH` 或在设置页手动指定路径。

### 常用命令

```powershell
# 1. 运行桌面端开发版
.\gradlew.bat :app:run

# 2. 运行单元测试套件
.\gradlew.bat :app:test

# 3. 打包独立 UberJar（输出至 app/build/compose/jars/）
.\gradlew.bat :app:packageUberJarForCurrentOS

# 4. 打包 Windows 单文件安装包（自动读取并校验版本号，支持重复构建清理）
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
> - 主线发布版中「AI 爆点分析」入口目前为「敬请期待」状态，普通弹幕密度波形、直播打点、剪辑与语音字幕均可正常使用。
> - 独立 JAR 不内置 JVM；普通用户请直接从 [GitHub Releases](https://github.com/xzmliuxigua/melocap-desktop/releases/latest) 下载内置运行时的单文件安装包。
> - 打包脚本 `packaging/build-installer.ps1`、`packaging/publish-release.ps1` 与 `packaging/MeloCap.iss` 需保持 **UTF-8 with BOM** 编码，供 Windows PowerShell 5.1 与 Inno Setup 正确读取中文。

---

## 项目架构

```text
melocap-desktop/
├── app/
│   ├── src/main/kotlin/com/liverec/desktop/
│   │   ├── main.kt           # 程序入口、单实例文件锁、系统托盘、全局热键与通知
│   │   ├── core/             # HTTP 客户端、日志脱敏、二维码矩阵、桌面系统工具
│   │   ├── data/             # 配置模型、原子落盘、跨端导入导出、会话元数据与打点
│   │   ├── monitor/          # 串行轮询调度引擎、房间目录与状态管理
│   │   ├── platform/         # 8 大平台流解析与登录适配
│   │   ├── recorder/         # FLV/TS 拉流、关键帧对齐分段、不断流手动切段与崩溃抢救
│   │   ├── replay/           # 即时回放环形缓冲（内存/磁盘）、前瞻抓拍与弹幕激增检测
│   │   ├── danmaku/          # 实时弹幕采集、聊天流排版、ASS/XML 导出与 Skia 压制渲染
│   │   ├── player/           # 媒体探测、时间轴模型与内置播放控制
│   │   ├── editing/          # 多项目剪辑时间线、素材解析、口播裁剪与 FFmpeg 导出管线
│   │   ├── postprocess/      # 转码任务队列与 GPU 硬件编码器探测
│   │   ├── sniffer/          # 网页与直播流资源嗅探
│   │   ├── translate/        # 应用内可卸载语音识别与双语字幕框架
│   │   └── ui/               # Compose Desktop 界面、9 国语言包、主题与可交互组件
│   └── src/test/kotlin/      # 录制、弹幕、即时回放、剪辑与 9 语言 UI 自动化测试
├── packaging/                # Windows 图标、Inno Setup 安装脚本与便携包构建脚本
└── docs/                     # 展示资源与架构设计文档
```

---

## 致谢与合规声明

- 本项目仅供个人学习、技术研究与个人收藏备份使用，请遵守各直播平台用户协议与相关法律法规，尊重主播与版权方权益。
- 项目中涉及 FFmpeg 调用遵循其开源许可，详见 [packaging/FFmpeg-LICENSE.txt](packaging/FFmpeg-LICENSE.txt)。
