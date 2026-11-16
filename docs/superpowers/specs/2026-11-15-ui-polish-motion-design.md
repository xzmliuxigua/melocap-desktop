# LiveRec Desktop 桌面端质感精修与丝滑动效设计规范

> **日期**：2026-11-15
> **范围**：保留现有架构布局与双主题色板（深色/浅色），参考 BililiveRecorder / biliup Desktop、Apple HIG / Fluent 2 桌面规范以及 Compose Desktop Spring Physics 最佳实践，系统性清除原生 Material 3 移动端违和控件、统一桌面视觉度量并建立全应用丝滑微动效体系。

---

## 1. 设计原则与边界 (Design Principles & Non-Goals)

1. **保留现有框架与双主题配色**：保留现有 7 栏侧边导航、主播监控网格、录播媒体库两级结构、设置分栏及 [Theme.kt](file:///e:/AI！/app/src/main/kotlin/com/liverec/desktop/ui/theme/Theme.kt) 定义的表面层级与语义色。
2. **去 Android 水波纹化**：桌面按钮、侧栏导航、开关、卡片操作全面关闭圆形 ink ripple（`indication = null`），采用悬停染色 + 轻按弹簧微缩（`0.97f`）与手型指针（`PointerIcon.Hand`）。
3. **高效率短周期动效**：即时交互控件 `140–220ms`（中/高刚度无过冲弹簧），布局展开/网格重排低刚度弹簧；绝不增加额外常驻无限帧循环，保持空闲态零开销。
4. **严格守住测试与工程契约**：
   - 保留 `NavItem`、`SettingsTab`、`DarkAppColors` / `LightAppColors`、`shouldShowOnboarding`、`LiveAlertPopupManager.calculateToastBounds`；
   - 保留 `streamerBadgesOf(streamer)` 返回契约供单元测试校验，仅在视觉展示层收敛冗余默认继承徽标；
   - 严格遵循 `AGENTS.md` §5 规范（语义色、等宽数字 `tnum`、`PulsingIndicator`、`AppTooltip`、右键菜单 `ContextMenuArea`、最小窗口 `980×640`）。

---

## 2. 共享基础设施组件设计

### 2.1 动效规范中心 (`ui/components/AppMotion.kt`)
- **标准时长与缓动**：
  - `QuickDurationMs = 140` / `PageEnterMs = 200` / `PageExitMs = 130` / `DrillMs = 240`
- **物理弹簧规格（Zero-Bounce Crisp Desktop Springs）**：
  - `PressSpring`: `spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumHigh)` — 用于按键微缩 `1f <-> 0.97f`
  - `ControlSpring`: `spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium)` — 用于开关滑块、分段指示器滑动、侧栏激活条高度
  - `ExpandSpring`: `spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow)` — 用于 `animateContentSize`、条件横幅展开、列表/网格 `animateItem`
  - `ProgressSpring`: `spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow)` — 用于磁盘空间进度条与转码任务进度平滑插值
- **空间过渡规格**：
  - `pageTransitionSpec()`: 淡入 + 轻微 Y 轴浮现（`+8.dp` -> `0.dp`） / 快速淡出，用于 `MainWindow` 主导航与 `SettingsScreen` 标签页切换；
  - `drillTransitionSpec(isForward: Boolean)`: `AnimatedContent` 左右 `1/6` 宽度推拉 + 淡入淡出，用于 `LibraryScreen` 房间列表 ↔ 场次网格；
  - `Modifier.desktopPressScale(interactionSource, enabled, targetScale = 0.97f)`: 基于 `collectIsPressedAsState()` 的轻量按压缩放修饰符。

### 2.2 轻量桌面控件库 (`ui/components/DesktopControls.kt`)
1. **`DesktopFilterPill`**:
   - 替代 Material 3 方形 `FilterChip`；高度 `30.dp`，胶囊圆角 `AppDimens.RadiusPill`，`indication = null`，平滑背景与边框过渡，可选前置图标，支持 `desktopPressScale`。
2. **`DesktopSegmentedControl<T>`**:
   - 基于 `BoxWithConstraints` 测量等宽槽位，底层白色/深色高亮胶囊通过 `animateDpAsState(ControlSpring)` 丝滑滑动；用于监控页状态筛选（全部/录制中/直播中/未开播）、设置页深浅主题切换、主播编辑页三态继承开关。
3. **`DesktopDropdown<T>`**:
   - 替代高度突兀（`56.dp`）的 `OutlinedTextField + ExposedDropdownMenuBox`；高度 `34.dp`，`RadiusControl` 圆角，展开时边框平滑高亮至 `SystemGreen`、右侧箭头平滑旋转 `180°`，弹出菜单带当前勾选对勾。
4. **`DesktopSwitch`**:
   - `38.dp × 22.dp` 桌面滑动开关，替代粗大 Android `Switch`；轨道色 `animateColorAsState`，`18.dp` 圆滑块通过 `animateDpAsState(ControlSpring)` 位移，绑定无障碍语义（`Role.Switch`）。
5. **`DesktopSecondaryButton`**:
   - 统一 `height = 32.dp`、`RadiusControl` 描边次级按钮，支持悬停微亮底色与 `desktopPressScale`，统一替换各页面样式分裂的 `OutlinedButton`。
6. **`DesktopEmptyState`**:
   - 统一各屏幕空列表占位卡片（居中图标底圆 + 主标题 `15.sp` + 说明 `12.5.sp` + 可选主操作按钮）。

### 2.3 桌面滚动条包装 (`ui/components/AppScrollbar.kt`)
- 封装 Compose Desktop `VerticalScrollbar`（`6.dp` 滑块宽度、圆角、温和静默透明度 + 悬停显影，配色跟随 `AppleColors.LabelTertiary` / `LabelSecondary`），支持 `ScrollState`、`LazyListState`、`LazyGridState`。

---

## 3. 各界面具体打磨清单

1. **主框架 ([MainWindow.kt](file:///e:/AI！/app/src/main/kotlin/com/liverec/desktop/ui/MainWindow.kt))**：
   - 主侧栏去掉四边闭合 `.border(0.8.dp, ...)`，改为靠内容区一侧的 **单边发丝分割线**；
   - 主导航切换使用 `AppMotion.pageTransitionSpec()`；打开/返回使用说明 `UsageScreen` 使用水平空间推拉过渡；
   - `MacSidebarItem` 增加 `indication = null`、`desktopPressScale(0.98f)`、绿色激活指示条高度弹簧展开，以及鼠标悬停/选中时文本轻微右移（`2.dp`）；
   - 侧栏底部磁盘占比条接入 `animateFloatAsState(ProgressSpring)`。
2. **主播监控中心 ([MonitorScreen.kt](file:///e:/AI！/app/src/main/kotlin/com/liverec/desktop/ui/screens/MonitorScreen.kt))**：
   - 标题统一 `24.sp`，操作栏次级按钮改用 `DesktopSecondaryButton`；
   - 状态切换接入滑动指示胶囊 `DesktopSegmentedControl`，平台筛选改用 `DesktopFilterPill`；
   - `watchOnlyLiveStreamers` 提示横幅包裹 `AnimatedVisibility` 垂直平滑展开/收起；
   - `LazyVerticalGrid` 补齐右侧 `AppVerticalScrollbar` 并开启卡片 `animateItem()` 重排动画；
   - `MacStreamerCard` 统一复用 `StreamerAvatar`（彻底解决无头像时文字硬塞入小圆圈的问题），视觉层折叠冗余默认继承角标，卡片内容接入 `animateContentSize(ExpandSpring)`。
3. **录播媒体库 ([LibraryScreen.kt](file:///e:/AI！/app/src/main/kotlin/com/liverec/desktop/ui/screens/LibraryScreen.kt))**：
   - 房间列表 ↔ 场次网格用 `AnimatedContent` 承载左右空间推拉过渡；
   - 平台筛选使用 `DesktopFilterPill`，列表/网格补充 `AppVerticalScrollbar` + `animateItem()`；
   - `SessionGridCard` 修复外层+内层 `clickable` 冲突，封面底部角标增加垂直暗化渐变遮罩（Scrim），提升 `9.sp/10.sp` 小字号至 `>=11.sp`。
4. **导出作品 / 剪辑专区 / 转码队列 ([ExportScreen.kt](file:///e:/AI！/app/src/main/kotlin/com/liverec/desktop/ui/screens/ExportScreen.kt)、[EditingScreen.kt](file:///e:/AI！/app/src/main/kotlin/com/liverec/desktop/ui/screens/EditingScreen.kt)、[ConversionScreen.kt](file:///e:/AI！/app/src/main/kotlin/com/liverec/desktop/ui/screens/ConversionScreen.kt))**：
   - 统一主标题字号（`24.sp`）、`DesktopEmptyState` 空态卡片、`DesktopSecondaryButton`、右侧 `AppVerticalScrollbar` 及 `animateItem()`；
   - 清理全站遗留 `9.sp–10.sp` 过小字号至 `>=11.sp`；
   - `ExportGridCard` 封面增加渐变遮罩；`ConversionScreen` 进度条接入 `animateFloatAsState(ProgressSpring)` 与 `animateContentSize()`。
5. **系统设置与信息页 ([SettingsScreen.kt](file:///e:/AI！/app/src/main/kotlin/com/liverec/desktop/ui/screens/SettingsScreen.kt)、[AboutScreen.kt](file:///e:/AI！/app/src/main/kotlin/com/liverec/desktop/ui/screens/AboutScreen.kt)、[UsageScreen.kt](file:///e:/AI！/app/src/main/kotlin/com/liverec/desktop/ui/screens/UsageScreen.kt))**：
   - 设置页子导航去掉四边黑框改为单侧发丝分割线，补全激活条弹簧与 `PointerIcon.Hand`、`AnimatedContent` 标签页切换；
   - 全部替换为 `DesktopDropdown`、`DesktopSwitch`、`DesktopSegmentedControl`（主题开关）、`DesktopFilterPill`（礼物门槛）、`DesktopSecondaryButton`；
   - 设置内容与日志区域、`AboutScreen`、`UsageScreen` 均补全 `AppVerticalScrollbar`。
6. **核心表单弹窗 ([AddStreamerDialog.kt](file:///e:/AI！/app/src/main/kotlin/com/liverec/desktop/ui/components/AddStreamerDialog.kt)、[EditStreamerDialog.kt](file:///e:/AI！/app/src/main/kotlin/com/liverec/desktop/ui/components/EditStreamerDialog.kt)、[DanmakuInspectorDialog.kt](file:///e:/AI！/app/src/main/kotlin/com/liverec/desktop/ui/components/DanmakuInspectorDialog.kt))**：
   - 弹窗下拉、三态继承开关、切换胶囊统一迁移至 `DesktopDropdown` / `DesktopSegmentedControl` / `DesktopFilterPill` / `DesktopSwitch` / `DesktopSecondaryButton`。

---

## 4. 验收与验证标准

1. 全量编译 `./gradlew.bat :app:test --rerun-tasks --console=plain` **零警告**通过；
2. 全部既有 `465` 项及新增组件几何/状态单测 100% PASS；
3. 手工走查深浅双主题在 980×640 安全边界下无挤压截断，所有列表带滚动条，点击及切换交互均具备克制丝滑的桌面微动效。
