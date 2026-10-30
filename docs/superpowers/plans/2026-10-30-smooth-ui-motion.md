# LiveRec Desktop 丝滑度与操作体验动效优化 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 为西瓜录制 PC 桌面端注入全套克制、优雅、轻量级的现代桌面动效（全局导航切页平滑过渡、侧边栏 Hover 触感反馈、媒体库双级相册式平移钻取、全屏播放器沉浸淡入与控制栏呼吸浮现），显著提升日常操作的丝滑质感，同时保持空闲时 0% CPU 占用与 355+ 单元测试 100% 绿线。

**Architecture:** 基于 Compose Multiplatform 现存的 `AnimatedContent`、`AnimatedVisibility` 与 `animateColorAsState` 原生动画体系，所有过渡均为状态驱动、有限时长（140ms ~ 220ms，`FastOutSlowInEasing` / `LinearOutSlowInEasing`），不增加外部依赖，不破坏现有数据模型与手势几何。

**Tech Stack:** Kotlin 2.0.21 / Compose Multiplatform Desktop 1.7.0 / Material3 / Skiko / JUnit4

**Spec:** `docs/superpowers/specs/2026-10-30-smooth-ui-motion-design.md`

## Global Constraints

- 构建与测试必须显式指定 JDK：`$env:JAVA_HOME="E:/AI/toolchain/jdk"; .\gradlew test`（本机无全局 JDK）
- 保持单元测试基线：目前 355 passed（0 failed, 0 skipped），任务完成后必须保持 **355+ passed, 0 failed, 0 skipped**
- 零空闲重绘铁律：严禁在常驻 UI 中引入无限循环 `rememberInfiniteTransition`，动效全部由用户行为或状态改变触发，保证静止状态下 CPU/GPU 0% 静默
- 色彩契约统一：必须使用 `AppleColors.*` 语义色彩，严禁在 Composable 内硬编码十六进制色值（AGENTS.md §5.1）
- 时间规范：切页与进入动效 180~220ms，微交互与悬浮 140ms，退出动效 150~180ms，绝不拖泥带水

## Review Focus

1. **快速连点切页**：快速连续点击左侧各个 Tab，`AnimatedContent` 必须平滑重定向，不得出现白屏、旧视图残留或组件崩溃。
2. **播放器开关与返回**：从媒体库打开视频播放器再点返回，底层的房间分组、录像卡片与滚动位置必须 100% 原样保留，播放器淡入淡出无闪烁。
3. **媒体库层级钻取**：进入房间录像列表与点击返回时，X 轴平移动画顺畅，且切换房间时重置到顶部，同一房间返回时不丢位置。
4. **悬停（Hover）与无鼠标设备**：侧边栏与卡片添加 Hover 状态监听，在鼠标移出、窗口失焦或点击时能正常平滑复原。
5. **暗黑模式与浅色模式切换**：动效与双主题无缝兼容，切换主题模式时颜色插值过渡正常，无突变色块。

---

## 任务拆解与实施步骤

### Task 1: 侧栏交互触感升级（Hover 响应与微色彩插值）

**Files:**
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/MainWindow.kt:425-460`

**Interfaces:**
- Consumes: `AppleColors.SurfaceHover`, `AppleColors.CardBackground`, `MutableInteractionSource`, `collectIsHoveredAsState`
- Produces: `MacSidebarItem` 在鼠标移入时平滑显现悬浮背景，未选中项悬浮呈现 140ms 柔和反馈

- [ ] **Step 1: 在 `MacSidebarItem` 中引入 `interactionSource` 与 Hover 状态监听**
  - 使用 `remember { MutableInteractionSource() }` 挂载到 item 行；
  - 使用 `val isHovered by interactionSource.collectIsHoveredAsState()` 探测鼠标悬停；
  - 计算目标背景色：`if (selected) AppleColors.CardBackground else if (isHovered) AppleColors.SurfaceHover else Color.Transparent`；
  - 维持 `animateColorAsState(targetBgColor, tween(140))` 平滑过渡。

- [ ] **Step 2: 验证编译与单测**
  - 运行: `$env:JAVA_HOME="E:/AI/toolchain/jdk"; .\gradlew compileKotlin test`
  - 期望: BUILD SUCCESSFUL，355 tests passed。

- [ ] **Step 3: 提交代码**
  - `git add app/src/main/kotlin/com/liverec/desktop/ui/MainWindow.kt`
  - `git commit -m "feat(ui): 侧边栏导航选项支持鼠标悬浮柔和高亮与动态反馈"`

---

### Task 2: 全局主导航切页动效（AnimatedContent 平滑淡入位移）

**Files:**
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/MainWindow.kt:167-195`

**Interfaces:**
- Consumes: `AnimatedContent`, `fadeIn`, `fadeOut`, `slideInVertically`, `togetherWith`
- Produces: 主工作区在不同一级页面（监控/媒体库/剪辑/导出/转码/设置/关于/排坑）之间平滑过渡

- [ ] **Step 1: 使用 `AnimatedContent` 包裹工作区页面切换**
  - 目标状态为 `Pair(usageOpen, selectedNav)`；
  - 定义 `transitionSpec`：
    - `(fadeIn(animationSpec = tween(200, easing = FastOutSlowInEasing)) + slideInVertically(animationSpec = tween(200, easing = FastOutSlowInEasing)) { (it * 0.02f).toInt() }) togetherWith fadeOut(animationSpec = tween(140, easing = LinearOutSlowInEasing))`；
  - 保证内部各个 Screen 保持现有逻辑完整无损。

- [ ] **Step 2: 验证编译与单测**
  - 运行: `$env:JAVA_HOME="E:/AI/toolchain/jdk"; .\gradlew compileKotlin test`
  - 期望: BUILD SUCCESSFUL，355 tests passed。

- [ ] **Step 3: 提交代码**
  - `git add app/src/main/kotlin/com/liverec/desktop/ui/MainWindow.kt`
  - `git commit -m "feat(ui): 主工作区导航切换支持平滑淡入与纵向微位移动效"`

---

### Task 3: 录播媒体库双级相册式平移钻取动效

**Files:**
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/screens/LibraryScreen.kt:300-340`

**Interfaces:**
- Consumes: `AnimatedContent`, `slideInHorizontally`, `slideOutHorizontally`, `fadeIn`, `fadeOut`
- Produces: 点击主播进入录像网格时从右向左轻微平移滑入，点击返回时从左向右平移滑出

- [ ] **Step 1: 将第二级（单主播录像网格）与第一级（主播房间列表）包装进 `AnimatedContent`**
  - 目标状态为 `val isOpen = openGroup != null`（或 `openGroup?.key`）；
  - 进入第二级（`isOpen == true`）：
    - `slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { it / 5 } + fadeIn(tween(180)) togetherWith slideOutHorizontally(tween(180, easing = FastOutSlowInEasing)) { -it / 5 } + fadeOut(tween(150))`；
  - 返回第一级（`isOpen == false`）：
    - `slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { -it / 5 } + fadeIn(tween(180)) togetherWith slideOutHorizontally(tween(180, easing = FastOutSlowInEasing)) { it / 5 } + fadeOut(tween(150))`；
  - 保持加载中和空提示在外部或平滑兜底。

- [ ] **Step 2: 验证编译与单测**
  - 运行: `$env:JAVA_HOME="E:/AI/toolchain/jdk"; .\gradlew compileKotlin test`
  - 期望: BUILD SUCCESSFUL，355 tests passed。

- [ ] **Step 3: 提交代码**
  - `git add app/src/main/kotlin/com/liverec/desktop/ui/screens/LibraryScreen.kt`
  - `git commit -m "feat(ui): 录播媒体库层级钻取支持相册级平移滑入与返回动效"`

---

### Task 4: 播放器沉浸式入场与控制栏呼吸显隐动效

**Files:**
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/MainWindow.kt:195-207`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/player/PlayerScreen.kt:410-480`

**Interfaces:**
- Consumes: `AnimatedVisibility`, `scaleIn`, `scaleOut`, `fadeIn`, `fadeOut`, `slideInVertically`, `slideOutVertically`
- Produces: 播放器打开/关闭具备优雅缩放与黑场渐变；控制条显示/隐藏平缓浮现与隐退

- [ ] **Step 1: `MainWindow.kt` 中使用 `AnimatedVisibility` 承载 `PlayerScreen`**
  - `AnimatedVisibility(visible = playback != null, enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.96f, animationSpec = tween(200, easing = FastOutSlowInEasing)), exit = fadeOut(tween(150)) + scaleOut(targetScale = 0.96f, animationSpec = tween(180)))`；
  - 内部在当前 `playback` 为空时可保持最后的请求引用或使用 `rememberUpdatedState`，确保退场动画平滑完成。

- [ ] **Step 2: `PlayerScreen.kt` 中使用 `AnimatedVisibility` 包裹顶部与底部控制栏**
  - 顶部栏：`enter = fadeIn(tween(160)) + slideInVertically(tween(180, easing = FastOutSlowInEasing)) { -it / 2 }`, `exit = fadeOut(tween(200)) + slideOutVertically(tween(200, easing = FastOutSlowInEasing)) { -it / 2 }`；
  - 底部控制栏：`enter = fadeIn(tween(160)) + slideInVertically(tween(180, easing = FastOutSlowInEasing)) { it / 2 }`, `exit = fadeOut(tween(200)) + slideOutVertically(tween(200, easing = FastOutSlowInEasing)) { it / 2 }`。

- [ ] **Step 3: 验证编译与单测**
  - 运行: `$env:JAVA_HOME="E:/AI/toolchain/jdk"; .\gradlew compileKotlin test`
  - 期望: BUILD SUCCESSFUL，355 tests passed。

- [ ] **Step 4: 提交代码**
  - `git add app/src/main/kotlin/com/liverec/desktop/ui/MainWindow.kt app/src/main/kotlin/com/liverec/desktop/ui/player/PlayerScreen.kt`
  - `git commit -m "feat(ui): 播放器支持影院级入场缩放渐变与控制栏平滑浮现动效"`

---

### Task 5: 主播卡片 Hover 响应与全量打包回归验证

**Files:**
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/screens/MonitorScreen.kt`

**Interfaces:**
- Consumes: `MutableInteractionSource`, `collectIsHoveredAsState`, `animateColorAsState`
- Produces: 未开播状态的主播卡片在鼠标移入时边框平滑高亮，增强桌面端可点击暗示

- [ ] **Step 1: 在 `MacStreamerCard` 中引入 Hover 边框动态过渡**
  - 挂载 `interactionSource`；
  - 未开播卡片（默认发丝边框 `AppleColors.HairlineBorder`）在 hover 时平滑过渡为 `AppleColors.HairlineBorderLight`（提升对比度与微光感）；
  - 录制中与直播中状态保持醒目的系统红/绿呼吸框。

- [ ] **Step 2: 全量回归测试与重新打包**
  - 运行: `$env:JAVA_HOME="E:/AI/toolchain/jdk"; .\gradlew test --rerun-tasks`
  - 运行: `$env:JAVA_HOME="E:/AI/toolchain/jdk"; .\gradlew packageUberJarForCurrentOS --rerun-tasks`
  - 期望: 355/355 单元测试全绿；产生最新的 `LiveRecDesktop-windows-x64-1.0.0.jar`。

- [ ] **Step 3: 提交代码与更新记忆文件**
  - `git commit -m "feat(ui): 主播卡片支持悬停边框高亮，完成桌面端全套丝滑动效升级"`
  - 更新 `C:\Users\xzm\.claude\projects\E--AI-\memory\liverec-desktop-project.md`。
