# 西瓜录制 - LiveRec Desktop (PC 桌面专业版)

西瓜录制（LiveRec Desktop）是一款为 Windows 打造的现代化、高可用、多平台全自动直播监控与无损录制软件。基于 **Compose Multiplatform (Desktop) + Kotlin 2.0.21** 构建，完整继承移动端（位于 `E:\AI`）验证过的万行核心逆向解析算法与流式录制引擎，并针对 PC 桌面环境提供了硬件加速转码、系统托盘常驻、气泡通知与录播媒体大盘等深度桌面端专属适配。

---

## 🌟 核心特性与架构全景

### 1. 深度对齐移动端核心协议与解析引擎
* **多平台原生解析与免环境执行**：
  * **Bilibili**：分离状态探测与流提取，支持纯算法 Wbi 签名与 SESSDATA 高清凭据透传，集成纯 Kotlin 实现的二维码登录矩阵算法，原生 WebSocket 弹幕解包。
  * **抖音 (Douyin)**：移动端 SSR 降级与 reflow 链，无缝解析 FLV/HLS 高清原画流，手写轻量 Protobuf 弹幕协议反序列化。
  * **虎牙 (Huya)**：移动端 API 接入，纯 MD5 逆向反签名算号（`antiCode` / `wsSecret`，自动补全 24 小时有效防盗链 Token），支持 Tars 协议二进制弹幕。
  * **斗鱼 (Douyu)**：纯算法 MD5 迭代加密算号链（免混淆 JS 执行器），裸 TCP 8601 双向长连接弹幕服务。
  * **快手 (Kuaishou)**：设备 DID/Cookie 会话维持，接口双通道降级取流。
* **字节级流式追加与关键帧分段（零重编码）**：
  * 纯内存 FLV Tag 顺序追加与 HLS TS 188 字节包解析，CPU 消耗低至 1% 以下。
  * **AVC NALU 关键帧精准探测**（`FrameType == 1`），保证每个切片分段皆对齐 IDR 关键帧，彻底杜绝切片视频首段花屏、卡顿与声音不同步。
  * **时间戳基准归零**：每个分段独立重置输出为 0 基准时间轴，符合各大视频播放器与剪辑软件标准。
* **高鲁棒性抗崩溃防御体系**：
  * 正在写入分段统一携带 `.flv.part` 临时后缀，写毕后原子重命名 (`renameTo`)。
  * 核心 IO 线程每 5 秒触发 `fsync`（`FileDescriptor.sync()`），遭遇异常断电或蓝屏至多损失数秒末尾尾随数据。
  * **崩溃自动抢救（`recoverOrphans`）**：每次启动自检自动救回异常残留的 `.part` 文件，丢弃小于 9 字节的空文件，安全恢复历史录制产物。
* **串行调度与防风控避让**：
  * 单协程串行轮询调度，结合房间 ID 取模 jitter 抖动分散请求，采用封顶 15 分钟的指数退避策略。
  * 遇到 HTTP 444 或平台限流自动触发 30 分钟硬熔断保护；录制中的房间自动暂停轮询以节省网络带宽与规避频控。

---

### 2. PC 桌面专属增强能力
* **Windows 系统托盘与最小化常驻**：
  * 支持关闭窗口时自动最小化至系统托盘，后台静默监控。
  * 托盘动态状态 Tooltip（实时展示录制路数），托盘右键快捷菜单支持一键启停监控或快速恢复窗口。
* **原生开播桌面气泡通知**：
  * 监控到主播开播后，通过系统托盘推送原生 Balloon 桌面通知。
* **单实例互斥锁保障**：
  * 采用 `RandomAccessFile.channel.tryLock()` 文件锁机制，防止用户无意重复双击启动导致文件 IO 冲突。
* **FFmpeg 本地集成与硬件加速后处理流水线**：
  * **秒级无损转封装**：FLV 秒转 MP4，修复流容器 metadata 并置前 `faststart` 索引。
  * **软字幕 MKV 封装**：将录制的弹幕导出为 ASS 格式后，无损封装进 MKV 视频，主流播放器（PotPlayer、VLC）支持一键开启/隐藏字幕。
  * **GPU 硬件加速弹幕硬压制**：自动探测本机显卡驱动（NVIDIA NVENC / Intel QuickSync / AMD AMF），弹幕硬压制速度提升 5~10 倍。
* **纯 Kotlin 零依赖二维码生成器**：
  * 算法完整实现 Byte 模式、ECC M 纠错码与 Reed-Solomon 多项式除法，无需依赖外部二维码库即可在 Compose 界面上高清晰度绘制 Bilibili 扫码登录点阵。
* **现代双栏桌面大屏 UI**：
  * 响应式侧边导航栏，实时显示直播路数、录制路数与转码任务徽标。
  * 整合监控列表、实时码率大盘、媒体库历史回放、转码队列与系统设置五大板块。

---

## 📂 源码目录结构

```
E:\AI！/
├── app/
│   ├── src/main/kotlin/com/liverec/desktop/
│   │   ├── main.kt                     # 桌面端程序入口、文件锁、托盘与桌面气泡通知
│   │   ├── core/                       # 核心基础设施 (Http、AppLog、DesktopUtils、QrCode)
│   │   ├── data/                       # 数据模型、原子持久化 (MonitorStore, SessionMeta, Credentials)
│   │   ├── monitor/                    # 调度核心 (MonitorEngine, MonitorHost, RoomDirectory)
│   │   ├── platform/                   # 5大直播平台逆向解析与流提取
│   │   │   ├── bilibili/               # B站解析器、Wbi、SESSDATA、WSS 协议
│   │   │   ├── douyin/                 # 抖音 SSR/reflow、Protobuf 弹幕解析
│   │   │   ├── huya/                   # 虎牙 antiCode 算号签名、Tars 协议
│   │   │   ├── douyu/                  # 斗鱼 MD5 算号链、TCP 8601 长连接
│   │   │   └── kuaishou/               # 快手 DID/Cookie 双通道取流
│   │   ├── recorder/                   # 录制引擎 (Flv 字节解析、SegmentWriter、RecordingStorage)
│   │   ├── danmaku/                    # 弹幕引擎 (JSONL 追加落盘、ASS 轨道导出、XML 导出)
│   │   ├── postprocess/                # FFmpeg 进程调度、GPU 硬件探测、MP4/MKV/硬压制任务
│   │   └── ui/                         # Compose Desktop 界面
│   │       ├── MainWindow.kt           # 侧边导航栏与主窗口容器
│   │       ├── Format.kt               # 码率、时间戳、时长格式化工具
│   │       ├── screens/                # 五大核心屏幕
│   │       │   ├── MonitorScreen.kt    # 主播监控看板、开播指示卡片、平台过滤
│   │       │   ├── DashboardScreen.kt  # 录制大盘、多路实时码率/写入量、手动录制栏
│   │       │   ├── LibraryScreen.kt    # 录播媒体库、一键播放、打开目录、转码导出
│   │       │   ├── ConversionScreen.kt # FFmpeg 后处理队列、进度条、取消/重试
│   │       │   └── SettingsScreen.kt   # 轮询参数、目录选择、GPU 探测、扫码登录、运行日志
│   │       └── components/             # 通用组件 (BilibiliQrDialog, AddStreamerDialog 等)
│   └── src/test/kotlin/                # 自动化测试套件 (FlvTest, QrCodeTest, WbiTest, HuyaAntiCodeTest 等)
├── 启动西瓜录制.bat                     # 双击直接启动独立桌面应用
├── 运行调试.bat                         # 控制台调试模式启动（查看实时日志与流式 Tag）
├── 打包编译.bat                         # 打包独立 UberJar（测试需单独执行）
├── gradlew.bat                         # Gradle Wrapper (Gradle 9.7.1)
└── build.gradle.kts                    # 根构建配置
```

---

## 🚀 启动与使用指南

### 环境要求
* **操作系统**：Windows 10 / Windows 11 (x64)
* **运行时环境**：已就绪于 `E:\AI\toolchain\jdk` (Eclipse Temurin JDK 21.0.6)。启动脚本会自动检测并优先使用该独立 JDK。

### 1. 快捷启动
* **一键启动**：直接双击根目录下的 **`启动西瓜录制.bat`**。应用将在后台以桌面程序运行，右下角托盘出现绿色西瓜录制图标。
* **新版对比**　退出原版后双击 `打开 UI 体验.bat`。新版沿用当前 Windows 用户的主播、配置和录制目录，修改设置或删除媒体会影响原版。本次启动暂停自动监控，点击监控页的「调度已暂停」即可启用。切回原版前，点顶部「退出对比」并确认。两个版本共用单实例锁。
* **控制台调试启动**：双击 **`运行调试.bat`**。该模式会打开黑底控制台窗口，实时滚动显示拉流、解析、切段与写入日志，方便排查问题。

### 2. 自动化构建与测试
* 双击 **`打包编译.bat`** 仅执行 `packageUberJarForCurrentOS`，不会自动执行测试。
* 开发验证需先显式运行 `gradlew.bat test`，再执行打包。依赖本机工具的测试须准备隔离目录和合成媒体夹具，核对跳过数。
* 默认 JAR 输出至 `app/build/compose/jars/LiveRecDesktop-windows-x64-1.0.0.jar`。JAR 不包含 JVM，单独使用需要 Java 21；独立便携 ZIP 随包带运行时、启动脚本和 FFmpeg 工具。
* 本次发布分支的 AI 爆点入口和专用模型设置显示“敬请期待”；普通弹幕密度、手动剪辑及语音字幕照常保留。

---

## 🎯 移动端与桌面端对比

| 核心维度 | 移动端（`E:\AI`） | 桌面端（`E:\AI！`） |
|---|---|---|
| **界面框架** | Jetpack Compose (Android) | Compose Multiplatform Desktop (Skia) |
| **后台保活** | 依靠前台服务与电池白名单，易被厂商清理 | 原生常驻 Windows 系统托盘，永不被杀 |
| **通知机制** | Android Notification Manager | Windows 原生托盘气泡通知 |
| **转码压制** | 依赖系统 MediaCodec，硬件兼容性差异大 | 独立调用 FFmpeg，支持 NVENC/QSV/AMF 硬件加速 |
| **存储访问** | Android Scoped Storage / SAF 权限受限 | 任意本地磁盘/SSD、NAS 映射盘、移动硬盘，带容量防护 |
| **流处理算法** | FLV Tag 顺序追加、IDR 对齐分段、时间轴归零 | **100% 算法对齐**，无损录制产物格式完全一致 |
| **弹幕格式** | JSONL 落盘 + ASS 碰撞规避 + B站 XML | **100% 算法对齐**，毫秒对齐音画时间轴 |
