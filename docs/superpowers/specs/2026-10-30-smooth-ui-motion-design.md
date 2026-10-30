# LiveRec Desktop 丝滑度与操作体验动效优化设计

> **作者**：Antigravity  
> **日期**：2026-10-30  
> **状态**：Design Approved by User Request ("你看着办")  
> **技术栈**：Compose Multiplatform Desktop, Skiko, Kotlin 2.0.21  

---

## 1. 目标与设计意图 (Intent & Why)

### 现状痛点
用户提出「能不能让软件用起来更丝滑，添加一些动画优化一下操作体验」。
经排查目前桌面端 UI 交互链路，发现主要存在以下体验硬伤：
1. **主导航瞬间硬切**：在 `MainWindow` 切换侧栏选项（监控 / 媒体库 / 剪辑 / 导出 / 转码 / 设置 / 关于）时，右侧主视图硬跳切，缺乏现代桌面端（如 macOS Ventura+ / 剪映 / Linear）的层级平滑流动感。
2. **侧边栏与卡片缺乏鼠标悬浮（Hover）响应**：桌面应用最关键的微反馈是鼠标滑过时的响应；目前侧栏仅有选中状态变化，卡片无 Hover 微光高亮。
3. **媒体库层级钻取瞬间突变**：在 `LibraryScreen` 中点击主播卡片进入该主播的所有录播网格，以及点击返回时，页面内容生硬变换，缺乏相册/文件管理器级别的纵深平移过渡。
4. **播放器与浮层控制栏生硬闪现**：全屏播放器打开/退出无任何缩放淡入，播放器内部控制条隐藏/显现也是直接硬切。

### 核心目标 (Goals)
1. **全局主导航平滑过渡**：在 `MainWindow` 引入 `AnimatedContent`，页面切换时带来微妙且克制的淡入平移（Fade + 微量 Y 轴位移）。
2. **侧边栏鼠标交互触感**：`MacSidebarItem` 补齐 Hover 状态柔和过渡（`AppleColors.SurfaceHover`，140ms 平滑色彩插值）。
3. **媒体库相册级层级平移**：`LibraryScreen` 第一级（主播汇总）与第二级（单主播录像网格）切换时，使用顺滑的 X 轴横向滑动淡入淡出（Slide-in / Slide-out + Crossfade）。
4. **播放器入场/退场与控制条呼吸动效**：
   - 播放器整体使用 `AnimatedVisibility` 承载，入场带 0.96x 微缩放与淡入，退场平滑淡出收缩；
   - 播放器顶栏/底栏控制条使用 `AnimatedVisibility` 垂直平滑滑入/滑出。
5. **零多余开销与防卡顿铁律**：所有动效均基于有限时长的状态驱动插值（`tween(140~220ms)`），不引入任何常驻无限动画循环，保障空闲态 CPU/GPU 0% 绝对静默。

### 非目标 (Non-Goals)
- 不做花哨、冗长、阻碍效率的无意义长动效（所有交互过渡时间严格控制在 140ms ~ 220ms 黄金区间，确保迅捷干脆）。
- 不破坏现有的无损剪辑时间线手势几何体系（保持剪辑专区 267+ 单元测试基线 100% 稳定）。

---

## 2. 动效规约与交互矩阵 (Motion Specs)

### A. 全局主导航切换 (`MainWindow.kt`)
- **组件**：`AnimatedContent(targetState = selectedNav)`
- **进入过渡**：`fadeIn(tween(200, easing = FastOutSlowInEasing)) + slideInVertically(tween(200, easing = FastOutSlowInEasing)) { (it * 0.02f).toInt() }`
- **退出过渡**：`fadeOut(tween(140, easing = LinearOutSlowInEasing))`
- **体验感受**：轻盈浮现，丝滑流畅，内容不会有剧烈的跳动。

### B. 侧栏菜单 Hover 与触感反馈 (`MainWindow.kt - MacSidebarItem`)
- **交互状态**：`interactionSource = remember { MutableInteractionSource() }`, `isHovered by interactionSource.collectIsHoveredAsState()`
- **背景色彩计算**：
  - `selected`: `AppleColors.CardBackground`
  - `isHovered && !selected`: `AppleColors.SurfaceHover`
  - `default`: `Color.Transparent`
- **过渡规范**：`animateColorAsState(targetBgColor, tween(140))`

### C. 录播媒体库层级钻取与返回 (`LibraryScreen.kt`)
- **组件**：`AnimatedContent(targetState = openGroup != null)`
- **钻取进入（Drill-down to SessionGrid）**：
  - 进入：`slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { it / 6 } + fadeIn(tween(200))`
  - 退出：`slideOutHorizontally(tween(180, easing = FastOutSlowInEasing)) { -it / 6 } + fadeOut(tween(160))`
- **返回列表（Pop back to RoomList）**：
  - 进入：`slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { -it / 6 } + fadeIn(tween(200))`
  - 退出：`slideOutHorizontally(tween(180, easing = FastOutSlowInEasing)) { it / 6 } + fadeOut(tween(160))`

### D. 播放器全屏沉浸入场与控制栏显隐 (`PlayerScreen.kt`)
- **全屏播放器入场**：
  - `AnimatedVisibility(visible = playback != null)`
  - `enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.96f, animationSpec = tween(200, easing = FastOutSlowInEasing))`
  - `exit = fadeOut(tween(160)) + scaleOut(targetScale = 0.96f, animationSpec = tween(180))`
- **控制栏自动浮现/隐去**：
  - 顶部栏：`enter = fadeIn(tween(160)) + slideInVertically(tween(180)) { -it / 2 }`, `exit = fadeOut(tween(200)) + slideOutVertically(tween(200)) { -it / 2 }`
  - 底部栏：`enter = fadeIn(tween(160)) + slideInVertically(tween(180)) { it / 2 }`, `exit = fadeOut(tween(200)) + slideOutVertically(tween(200)) { it / 2 }`

### E. 主播卡片 Hover 响应 (`MonitorScreen.kt`)
- **卡片边缘高亮**：
  - 鼠标悬浮于卡片时，未开播卡片的灰色细发丝边框平滑过渡为更清透的边框高亮（`AppleColors.HairlineActive`），直观呈现桌面端操作层级。

---

## 3. 验收标准与回归测试 (Verification)
1. **测试用例保持 100% 通过**：全套 355+ 单元测试不发生任何损坏或行为破坏。
2. **流畅度检测**：
   - 快速在侧边栏点击各个 Tab，页面过渡无卡顿、无残影、无状态丢失；
   - 快速在录播媒体库进出主播房间，列表滚动位置正确保留，滑动过渡丝滑自然；
   - 打开/关闭视频播放器，黑场入场带柔和缩放，控制栏在鼠标静止 2.5 秒后平缓隐去，鼠标晃动瞬间柔和浮现。
3. **空闲 CPU 检测**：静止状态下无无限重绘，Skia 渲染帧循环空闲。
