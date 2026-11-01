# UI 全局现代化排版与审美重构设计方案

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 全面重构 LiveRec Desktop 的 UI 视觉层级、色彩质感、排版布局与控件审美，打造媲美 Raycast / Linear / 剪映专业版的现代桌面端设计。

**Architecture:** 
1. 升级 `Theme.kt` 色彩系统与表面层级（提升暗黑模式景深与层次感，优化对比度与字阶系统）；
2. 重构 `MainWindow.kt` 导航侧边栏（宽度自适应、精致激活态胶囊、底部运行态与磁盘监视微型仪表盘）；
3. 压缩并聚合 `MonitorScreen.kt` 四层堆叠头部为两层现代化工具栏（标题+操作组同行，搜索+状态分段+平台过滤高效聚合），优化 `MacStreamerCard` 质感（悬浮卡片、柔和发光状态、精致芯片标签、内联操作栏）；
4. 优化 `LibraryScreen.kt` 与 `SettingsScreen.kt` 的分组卡片排版，实现全应用统一的现代设计语言。

**Tech Stack:** Compose Desktop (1.7.0), Jetpack Compose Material3, Skia / Skiko GPU rendering.

---

## 视觉重构四大支柱

1. **色彩与质感升级 (Color Depth & Surface Hierarchy)**
   - 彻底解决暗黑模式下“背景与卡片同色发灰发泥”的低对比度问题；
   - 建立 4 级清晰表面深度：`WindowBackground` (#0D0E11) -> `SidebarBackground` (#131418) -> `CardBackground` (#181A20) -> `SurfaceElevated` (#22252D)；
   - 引入精致的发丝细边框 (#262933) 与柔和高光状态 (#323642)；
   - 彻底清除所有 Screen 中的硬编码色值（如 `Color(0xFF4A4B50)`），统一走 `AppleColors` 语义颜色。

2. **排版压缩与头部重整 (Header & Toolbar Modernization)**
   - 消除 `MonitorScreen` 垂直堆叠的 4 层头部（标题行、按钮行、搜索状态行、平台 Chip 行），压缩重组为双层专业工具栏；
   - 节省 100+ dp 垂直高度，让关键监控卡片第一时间呈现，消除大屏或高 DPI 缩放下被挤出视口的尴尬。

3. **微型控件与人体工学 (Micro-widgets & Ergonomics)**
   - 侧栏底部运行态与存储空间重新设计为胶囊微组件，提供等宽数字（tnum）与平滑进度条；
   - 卡片状态徽标使用微型呼吸光晕（Glow Pill），告别刺眼的整圈粗边框；
   - 卡片快捷操作采用精致图标按钮，带统一 Tooltip 与悬浮高亮反馈。

4. **无缝兼容与测试防护 (Zero Regressions)**
   - 保持所有现有业务状态与事件回调契约不变；
   - 保留全部单实例 IPC、录制控制、弹幕分析、分段策略功能；
   - 确保全套 450+ 单元测试 100% 持续通过。

---

## 任务拆解 (Tasks)

### Task 1: 色彩体系与表面层级重构 (`Theme.kt`)

**Files:**
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/theme/Theme.kt`
- Test: `app/src/test/kotlin/com/liverec/desktop/ui/theme/ThemeColorsTest.kt`

- [ ] **Step 1: 编写 ThemeColors 单元测试**
  - 验证 `DarkAppColors` 与 `LightAppColors` 的关键对比度与非空语义。
- [ ] **Step 2: 运行测试验证**
- [ ] **Step 3: 更新 `Theme.kt` 配色与尺寸定义**
  - 调整 `DarkAppColors`：更纯正深邃的底色（#0E0F12），分明的侧栏（#141519），微凸卡片（#191B22），输入与浮层（#232630）；
  - 调整字阶语义色：LabelPrimary（#F5F6F8）、LabelSecondary（#9DA3AE）、LabelTertiary（#666B77）；
  - 升级 `AppDimens`：规范圆角为 12.dp 卡片圆角、8.dp 控件圆角、16.dp 胶囊圆角。
- [ ] **Step 4: 运行测试确保通过**

---

### Task 2: 导航侧边栏现代化重构 (`MainWindow.kt`)

**Files:**
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/MainWindow.kt`

- [ ] **Step 1: 优化侧边栏宽度与内边距**
  - 将侧栏宽度从挤迫的 200.dp 微调为舒适的 216.dp；
  - 优化 Logo 区域：加大品牌字距，微调西瓜图标与标题的间距与比例。
- [ ] **Step 2: 重构 `MacSidebarItem` 视觉表现**
  - 增加选中态的精致背景填充与左侧优雅高亮条；
  - 未选中态增加柔和的鼠标 Hover 反馈；
  - 数字徽标（如直播中/转码中）改为微型扁平胶囊。
- [ ] **Step 3: 重构底部系统状态卡片**
  - 运行状态胶囊：录制中显示红点渐变呼吸，空闲时显示沉稳状态；
  - 磁盘安全条：加入平滑的细线进度条（LinearProgressIndicator 样式）与等宽剩余空间展示。
- [ ] **Step 4: 编译并验证全屏与分屏下的排版**

---

### Task 3: 主播监控中心工具栏与卡片重构 (`MonitorScreen.kt`)

**Files:**
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/screens/MonitorScreen.kt`

- [ ] **Step 1: 合并操作按钮与标题至第一行 Header**
  - 左侧：标题“主播监控中心” + 紧凑副标题统计徽章（共 N 位 · 直播中 N · 录制中 N）；
  - 右侧：按钮组同行排布（一键全检、手动录制、启动/暂停调度、添加主播主操作按钮）。
- [ ] **Step 2: 聚合搜索栏、状态选择器与平台筛选至第二行 Filter Bar**
  - 左侧：紧凑搜索框（带清空按钮）+ 胶囊分段器（全部 / 录制中 / 直播中 / 未开播）；
  - 右侧/第二排：轻量平台筛选 Chip 组，消除不必要的垂直空隙。
- [ ] **Step 3: 重构 `MacStreamerCard` 主播卡片**
  - 卡片底色使用 `CardBackground` + 发丝边框 `HairlineBorder`，去除生硬刺眼的整圈红/绿粗边框；
  - 录制/直播状态仅在头像角标与右上角胶囊体现，保持卡片大面积视觉整洁；
  - 配置标签（分段、弹幕、自动录制）使用优雅半透明微型 Badge；
  - 底部操作按钮：使用统一的平滑图标操作条，带 Tooltip 提示与清晰的高亮反馈。
- [ ] **Step 4: 编译并确保无编译错误**

---

### Task 4: 录播媒体库与系统设置界面质感微调 (`LibraryScreen.kt` & `SettingsScreen.kt`)

**Files:**
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/screens/LibraryScreen.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/screens/SettingsScreen.kt`

- [ ] **Step 1: 优化媒体库分类与卡片视觉**
  - 主播目录列表项与视频网格卡片的字体层级、圆角和封面遮罩优化；
  - 播放时长与文件体积徽章加入半透明深色毛玻璃衬底。
- [ ] **Step 2: 优化设置页面分组卡片**
  - 采用 macOS 系统设置同款分组卡片风格（统一圆角与细分割线，设置项内边距匀称）；
  - 消除硬编码色值。
- [ ] **Step 3: 运行全量测试**
  - 运行 `export JAVA_HOME="E:/AI/toolchain/jdk" && ./gradlew test` 验证全部测试通过。

---

### Task 5: 打包构建并重启应用验证

- [ ] **Step 1: 打包 UberJar**
  - 运行 `./gradlew packageUberJarForCurrentOS --rerun-tasks`。
- [ ] **Step 2: 重启桌面端并验证**
  - 优雅终止旧进程，启动新进程；
  - 检查界面排版、对比度、操作流畅度与托盘联动。
