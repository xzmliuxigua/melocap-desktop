# LiveRec Desktop UI 质感精修与丝滑动效 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在保留现有布局与双主题色板的前提下，用共享桌面控件、单边分割线、桌面滚动条与物理弹簧微动效全面打磨主窗口、所有页面及核心弹窗。

**Architecture:** 新增 `AppMotion.kt`（弹簧/过渡常量与按压微缩 modifier）、`DesktopControls.kt`（轻量胶囊、分段滑块、紧凑下拉、桌面开关、次级按钮与空状态卡片）及 `AppScrollbar.kt`（统一桌面滚动条）；随后渐进替换 `MainWindow`、6 大业务页面及设置/主播弹窗中的原生 Material 3 控件与硬切状态。

**Tech Stack:** Kotlin 2.0.21, Compose Multiplatform Desktop 1.7.0, Material 3, Skiko, JUnit 4.

**Spec:** [2026-11-15-ui-polish-motion-design.md](file:///e:/AI！/docs/superpowers/specs/2026-11-15-ui-polish-motion-design.md)

## Global Constraints

- Gradle 运行必须前置 `$env:JAVA_HOME = "E:\AI\toolchain\jdk"`；全量编译与 `:app:test` 必须 **零警告**、100% 通过。
- 不改动任何核心业务契约：`NavItem`、`SettingsTab`、`DarkAppColors`/`LightAppColors` 明度顺序、`streamerBadgesOf` 返回集合、`shouldShowOnboarding`、`LiveAlertPopupManager.calculateToastBounds`。
- 遵守 `AGENTS.md` §5：禁止在 Screen 中硬编码色值；动态数字加 `TabularNumberStyle`（`tnum`）；图标按钮配 `AppTooltip`；保留 `ContextMenuArea` 与 `980×640` 最小尺寸。
- 桌面交互统一 `indication = null` + `PointerIcon.Hand`（禁用时不显示手型且不缩微）。

## Review Focus

- `DesktopSegmentedControl` / `DesktopDropdown` 在 `options` 为空或 `selected` 不在列表（配置遗留值）时下标越界或滑块偏移为负 -> 通过纯函数 `resolveSegmentedIndex` 下限钳制并单测覆盖。
- `MacStreamerCard` 视觉折叠默认标签不得篡改 `streamerBadgesOf(streamer)` -> 抽出纯函数 `compactDisplayBadgesOf(streamer)`，分别覆盖全默认与定制组合。
- `LibraryScreen` 房间→场次两级切换在房间被清理删除或快速来回点击时方向错误 -> 通过纯函数 `isDrillForwardTransition` 固定前后方向与键绑定并单测覆盖。
- 嵌套 `clickable` 冲突（`SessionGridCard` 内部图标与整卡互斥点击）及滚动条遮挡卡片右上/右侧区域 -> 外层统一留出合理右内边距与独立点按源。
- 滚动条在无滚动条目或空态页不能产生异常布局或遮挡空状态居中提示 -> `AppVerticalScrollbar` 封装于 `Box` 右缘独立悬浮层。

---

### Task 1: 动效中心与纯函数契约 (`AppMotion.kt` + `DesktopControlsMathTest.kt`)

**Files:**
- Create: `app/src/main/kotlin/com/liverec/desktop/ui/components/AppMotion.kt`
- Test: `app/src/test/kotlin/com/liverec/desktop/ui/components/DesktopControlsMathTest.kt`

**Interfaces:**
- Produces:
  - `object AppMotion`: `QuickDurationMs`, `PageEnterMs`, `PageExitMs`, `DrillMs`, `PressSpring`, `ControlSpring`, `ExpandSpring`, `ProgressSpring`, `pageTransitionSpec()`, `drillTransitionSpec(isForward: Boolean)`
  - `fun Modifier.desktopPressScale(interactionSource: InteractionSource, enabled: Boolean = true, targetScale: Float = 0.97f): Modifier`
  - Pure math helpers: `fun resolveSegmentedIndex(size: Int, rawIndex: Int): Int`, `fun isDrillForwardTransition(fromOpen: Boolean, toOpen: Boolean): Boolean`

- [ ] **Step 1: Write failing unit tests for motion/control helpers** in `DesktopControlsMathTest.kt`:
  - Assert `resolveSegmentedIndex(0, -1) == 0`, `resolveSegmentedIndex(4, -1) == 0`, `resolveSegmentedIndex(4, 2) == 2`, `resolveSegmentedIndex(4, 99) == 3`.
  - Assert `isDrillForwardTransition(false, true) == true`, `isDrillForwardTransition(true, false) == false`.
- [ ] **Step 2: Run test to verify failure**
  Run: `$env:JAVA_HOME = "E:\AI\toolchain\jdk"; .\gradlew.bat :app:test --tests "*DesktopControlsMathTest*" --console=plain`
  Expected: FAIL (unresolved references).
- [ ] **Step 3: Implement `AppMotion.kt`** matching the signatures above with `Spring.DampingRatioNoBouncy` physics, `AnimatedContentTransitionScope` helpers, and `desktopPressScale`.
- [ ] **Step 4: Run test to verify pass**
  Run: `$env:JAVA_HOME = "E:\AI\toolchain\jdk"; .\gradlew.bat :app:test --tests "*DesktopControlsMathTest*" --console=plain`
  Expected: PASS.

---

### Task 2: 桌面基础控件库与滚动条 (`DesktopControls.kt` & `AppScrollbar.kt`)

**Files:**
- Create: `app/src/main/kotlin/com/liverec/desktop/ui/components/DesktopControls.kt`
- Create: `app/src/main/kotlin/com/liverec/desktop/ui/components/AppScrollbar.kt`
- Test: `app/src/test/kotlin/com/liverec/desktop/ui/components/DesktopControlsMathTest.kt` (extend with pill/scrim helpers if any)

**Interfaces:**
- Consumes: `AppMotion`, `AppleColors`, `AppDimens`
- Produces:
  - `DesktopFilterPill(selected: Boolean, onClick: () -> Unit, label: String, modifier: Modifier = Modifier, leadingIcon: ImageVector? = null, leadingColor: Color? = null)`
  - `DesktopSegmentedControl<T>(options: List<T>, selected: T, labelFor: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier, iconFor: ((T) -> ImageVector)? = null)`
  - `DesktopDropdown<T>(options: List<T>, selected: T, labelFor: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true)`
  - `DesktopSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true)`
  - `DesktopSecondaryButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 0.dp), content: @Composable RowScope.() -> Unit)`
  - `DesktopEmptyState(icon: ImageVector, title: String, subtitle: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null)`
  - `AppVerticalScrollbar(scrollState: ScrollState / LazyListState / LazyGridState, modifier: Modifier = Modifier)`

- [ ] **Step 1: Create `DesktopControls.kt`** implementing all 6 composables with zero circular Material ripples (`indication = null`), `PointerIcon.Hand` (guarded by `enabled`), `animateDpAsState` sliding indicator / switch thumb, rotating chevron on dropdown, and accessibility semantics on `DesktopSwitch`.
- [ ] **Step 2: Create `AppScrollbar.kt`** exposing 3 typed `AppVerticalScrollbar` overloads (`ScrollState`, `LazyListState`, `LazyGridState`) using `androidx.compose.foundation.VerticalScrollbar`, `rememberScrollbarAdapter`, and `ScrollbarStyle` tinted with `AppleColors`.
- [ ] **Step 3: Verify compilation**
  Run: `$env:JAVA_HOME = "E:\AI\toolchain\jdk"; .\gradlew.bat :app:compileKotlin :app:testClasses --console=plain`
  Expected: `BUILD SUCCESSFUL`, zero warnings.

---

### Task 3: 主窗口外壳与侧栏升级 (`MainWindow.kt`)

**Files:**
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/MainWindow.kt`

**Interfaces:**
- Consumes: `AppMotion`, `AppleColors`

- [ ] **Step 1: Replace `MacSidebar` 4-side border with right-edge divider** — place a `0.8.dp` vertical divider `Box` on the right boundary of `MacSidebar`, remove `.border(0.8.dp, ...)` on `MacSidebar` surface.
- [ ] **Step 2: Upgrade page and UsageScreen transitions** — replace `Crossfade` on `selectedNav` with `AnimatedContent(..., transitionSpec = { AppMotion.pageTransitionSpec() })`, and animate `showUsageGuide` overlay transitions cleanly.
- [ ] **Step 3: Polish `MacSidebarItem` & Disk Bar** — add `desktopPressScale(0.98f)`, animate green indicator bar height (`0.dp <-> 18.dp`, `AppMotion.ControlSpring`), nudge active/hovered label slightly (`animateDpAsState`), and animate disk space fill fraction with `animateFloatAsState(AppMotion.ProgressSpring)`.
- [ ] **Step 4: Compile & run navigation test**
  Run: `$env:JAVA_HOME = "E:\AI\toolchain\jdk"; .\gradlew.bat :app:test --tests "*NavigationAndAboutTest*" --console=plain`
  Expected: PASS.

---

### Task 4: 主播监控中心精修与动效 (`MonitorScreen.kt`)

**Files:**
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/screens/MonitorScreen.kt`
- Test: `app/src/test/kotlin/com/liverec/desktop/ui/StreamerBadgesTest.kt` & `DesktopControlsMathTest.kt`

**Interfaces:**
- Consumes: `AppMotion`, `DesktopControls`, `AppVerticalScrollbar`, `StreamerAvatar`, `streamerBadgesOf`
- Produces: `fun compactDisplayBadgesOf(streamer: Streamer): List<StreamerBadge>` (pure helper preserving `streamerBadgesOf` intact)

- [ ] **Step 1: Add pure `compactDisplayBadgesOf` tests** in `DesktopControlsMathTest.kt`:
  - Assert default-all streamer renders 1 compact pill (`"自动录 · 默认"`);
  - Assert customized streamer (`segmentMinutes = 60`, `autoRecord = false`, `keepForever = true`) drops redundant inherit tags while keeping `"仅检测提醒"`, `"60m分段"`, `"永久保留"`.
- [ ] **Step 2: Run test to verify failure** on `compactDisplayBadgesOf`.
- [ ] **Step 3: Update `MonitorScreen.kt`**:
  - Unify title (`24.sp`), replace secondary `OutlinedButton`s with `DesktopSecondaryButton`, replace `StatusFilterTabs` with `DesktopSegmentedControl`, replace platform `FilterChip`s with `DesktopFilterPill`, use `DesktopEmptyState`;
  - Wrap `watchOnlyLiveStreamers` banner with `AnimatedVisibility`;
  - Add `AppVerticalScrollbar(gridState)` and `Modifier.animateItem()` on grid items;
  - In `MacStreamerCard`: replace partial avatar fallback with unified `StreamerAvatar(streamer = streamer, size = 44.dp)`, use `compactDisplayBadgesOf(streamer)`, add `animateContentSize(AppMotion.ExpandSpring)`, apply `indication = null` + `desktopPressScale` on `CardIconAction` and bottom `DesktopSecondaryButton`s.
- [ ] **Step 4: Run `StreamerBadgesTest` + `DesktopControlsMathTest`**
  Expected: PASS, zero warnings.

---

### Task 5: 录播媒体库空间钻取与卡片精修 (`LibraryScreen.kt`)

**Files:**
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/screens/LibraryScreen.kt`

**Interfaces:**
- Consumes: `AppMotion`, `DesktopControls`, `AppVerticalScrollbar`, `isDrillForwardTransition`

- [ ] **Step 1: Update header & filter controls** — unify title (`24.sp`), replace `OutlinedButton` & `FilterChip` with `DesktopSecondaryButton` & `DesktopFilterPill`, use `DesktopEmptyState`.
- [ ] **Step 2: Wrap Room list <-> Session grid in `AnimatedContent`** driven by `openGroup?.roomKey` using `AppMotion.drillTransitionSpec(isDrillForwardTransition(initialState != null, targetState != null))`, add `AppVerticalScrollbar` to both `LazyColumn` & `LazyVerticalGrid`, and add `Modifier.animateItem()` on items.
- [ ] **Step 3: Fix `SessionGridCard` & `RoomGroupRow`**:
  - Fix nested `clickable` ripple conflict in `SessionGridCard` (`indication = null` + independent button interaction sources);
  - Add dark vertical gradient Scrim behind thumbnail bottom overlay pills;
  - Elevate all `9.sp`/`10.sp` labels to `>=11.sp` (`11.sp`/`12.sp`);
  - Apply `desktopPressScale` and smooth hover transitions cleanly.
- [ ] **Step 4: Compile & verify tests**
  Expected: `BUILD SUCCESSFUL`, zero warnings.

---

### Task 6: 导出作品 / 剪辑专区 / 转码队列统一精修 (`ExportScreen.kt`, `EditingScreen.kt`, `ConversionScreen.kt`)

**Files:**
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/screens/ExportScreen.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/screens/EditingScreen.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/screens/ConversionScreen.kt`

**Interfaces:**
- Consumes: `AppMotion`, `DesktopControls`, `AppVerticalScrollbar`

- [ ] **Step 1: Polish `ExportScreen.kt`** — unify title (`24.sp`), replace `OutlinedButton` with `DesktopSecondaryButton` & empty card with `DesktopEmptyState`, add `AppVerticalScrollbar`, `animateItem()`, gradient cover Scrim on `ExportGridCard`, bump `9.sp/10.sp` labels to `>=11.sp`.
- [ ] **Step 2: Polish `EditingScreen.kt`** — unify title (`24.sp`), replace `OutlinedButton` & `EmptyHint` with `DesktopSecondaryButton` & `DesktopEmptyState`, add `AppVerticalScrollbar`, `animateItem()`, raise all `10.sp` metadata/subtitles to `11.sp–12.sp`.
- [ ] **Step 3: Polish `ConversionScreen.kt`** — unify title (`24.sp`), `DesktopSecondaryButton`, `DesktopEmptyState`, `AppVerticalScrollbar`, `animateItem()`, smooth task progress via `animateFloatAsState(AppMotion.ProgressSpring)` and `animateContentSize` on `MacTaskCard`.
- [ ] **Step 4: Compile & check warnings**
  Expected: `BUILD SUCCESSFUL`, zero warnings.

---

### Task 7: 系统设置、关于、使用指南与核心弹窗统一精修 (`SettingsScreen.kt`, `AboutScreen.kt`, `UsageScreen.kt`, Dialogs)

**Files:**
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/screens/SettingsScreen.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/screens/AboutScreen.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/screens/UsageScreen.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/components/AddStreamerDialog.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/components/EditStreamerDialog.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/components/DanmakuInspectorDialog.kt`

- [ ] **Step 1: Polish `SettingsScreen.kt` shell & tabs** — replace left sub-nav 4-side `.border` with single right hairline divider, animate sub-nav indicator bar/hover/`PointerIcon.Hand`/`indication = null`, wrap right content tab swap with `AnimatedContent(..., AppMotion.pageTransitionSpec())`, add `AppVerticalScrollbar` to both settings content pane and log viewer `LazyColumn`.
- [ ] **Step 2: Replace stock Material 3 controls in `SettingsScreen.kt`** — migrate all `Switch` -> `DesktopSwitch`, `OutlinedTextField` dropdown triggers -> `DesktopDropdown`, theme selector `FilterChip` -> `DesktopSegmentedControl`, gift price `FilterChip` -> `DesktopFilterPill`, `OutlinedButton` -> `DesktopSecondaryButton`, conditional sections (`recordDanmakuGift`, `cleanup.enabled`, `detectedEncoder`) -> `AnimatedVisibility`.
- [ ] **Step 3: Polish `AboutScreen.kt`, `UsageScreen.kt`, `AddStreamerDialog.kt`, `EditStreamerDialog.kt`, `DanmakuInspectorDialog.kt`** — add `AppVerticalScrollbar` to About/Usage, upgrade buttons/toggles/dropdowns/pills to `DesktopControls`, preserve all tests (`SettingsTabTest`, `Batch4UiFixesTest`).
- [ ] **Step 4: Run full clean test suite**
  Run: `$env:JAVA_HOME = "E:\AI\toolchain\jdk"; .\gradlew.bat :app:test --rerun-tasks --console=plain`
  Expected: `BUILD SUCCESSFUL`, zero compiler warnings, all 465+ tests pass (`0` failures, `0` skipped).
