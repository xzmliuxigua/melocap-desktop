# LiveRec Desktop UI Redesign Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Implement the approved page-specific hybrid UI: operational monitoring, media-first library/export views, preserved adjustable editor workspace, and a unified theme/status/feedback system without changing recording or cross-platform contracts.

**Architecture:** Keep `MainWindow` as the shell and preserve the existing seven `NavItem` destinations, player overlay, editor full-window exception, and existing state holders. Add a small set of reusable Compose primitives for page headers, status badges, loading/empty/error states, feedback severity, and keyboard/focus semantics; then refactor each screen to consume those primitives while keeping its existing domain controller and persistence APIs. Extract pure presentation decisions (monitor phase mapping, view/filter state, task status labels, responsive geometry) into testable Kotlin functions instead of putting new business behavior in composables.

**Tech Stack:** Kotlin, Compose Desktop/Material 3, Skia/Compose offscreen scene tests, JUnit 4, Gradle; bundled JDK 21 at `E:\AI\toolchain\jdk` for verification and packaging.

**Spec:** `docs/superpowers/specs/2026-11-21-liverec-desktop-ui-redesign-design.md`

## Global Constraints

- Preserve the seven navigation destinations, player overlay/context restoration, editor resizable panes, undo/redo/autosave, and current editor return semantics.
- Preserve GOP/IDR-safe cutting, zeroed segment timestamps, `.part`/`fsync` atomic recording writes, decoupled danmaku, subtitle EXE protocol, media locks, config-transfer JSON, and all existing output formats.
- Do not merge subtitle/editor exports into `ConversionController.tasks`; do not invent a global task count or change task ownership semantics.
- Keep AI highlights visibly “敬请期待” and side-effect free on this release branch.
- Reuse `Theme.kt`, `AppleColors`, `StatusColors`, `AppDimens`, `DesktopFontFamily`, `TabularNumberStyle`, and `WatermelonIcon`; no screen-local hex colors.
- Dynamic values use `tnum`; recording status includes text plus icon/indicator and respects reduced motion; pure icon controls use `AppTooltip`; streamer/media entities retain `ContextMenuArea` actions.
- Preserve a 980×640 dp minimum window; test light/dark and simulated 1.0/1.5 density separately, and label simulated density versus real Windows DPI.
- Do not use physical mouse/keyboard injection, switch the input desktop, close a user-owned LiveRec process, write the production profile/recording root, or use real credentials/online recording in acceptance.
- Do not commit, push, overwrite existing delivery packages, or change Android code unless separately requested.

## Review Focus

1. **Monitor phase ambiguity:** `BACKOFF`/`DEAD`/`QUEUED` must not render as ordinary “未开播”; pin `MonitorPhase` to label/tone/action mappings in `MonitorPresentationTest`.
2. **Stable identity under refresh:** 50 long Chinese names and names differing only at the suffix must remain addressable without row reordering; pin stable sort/filter keys and detail lookup in `MonitorPresentationTest`.
3. **Destructive scope:** removing queue history, deleting output, deleting a session, and cancelling a task must stay distinct; pin task-action availability and conversion status mapping in `ConversionPresentationTest` and retain existing deletion tests.
4. **Editor keyboard safety:** Space must remain play/pause and never delete; preserve `EditorShortcutsTest` and add focus/tooltip assertions around timeline controls in the editor task.
5. **Theme/typography regression:** mixed Chinese/Latin/digits, status contrast, `tnum`, and current Canvas paths must remain valid in both themes/densities; rerun existing typography tests and add shared primitive snapshots/semantics where required.

---

### Task 1: Shared visual primitives, tokens, feedback, and shell contracts

**Files:**
- Create: `app/src/main/kotlin/com/liverec/desktop/ui/components/DesktopPageChrome.kt`
- Create: `app/src/main/kotlin/com/liverec/desktop/ui/components/DesktopStatus.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/theme/Theme.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/components/DesktopControls.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/components/StudioWorkspace.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/components/AppToastHost.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/MainWindow.kt`
- Create: `app/src/test/kotlin/com/liverec/desktop/ui/components/DesktopStatusTest.kt`
- Modify: `app/src/test/kotlin/com/liverec/desktop/ui/NavigationAndAboutTest.kt`
- Modify: `app/src/test/kotlin/com/liverec/desktop/ui/theme/ThemeColorsTest.kt`

**Interfaces:**
- Produces `@Composable fun DesktopPageHeader(title: String, description: String?, breadcrumb: String?, actions: @Composable RowScope.() -> Unit, modifier: Modifier = Modifier)` for all non-editor pages.
- Produces `enum class DesktopStatusTone { Neutral, Info, Good, Warning, Critical }` and `data class DesktopStatusModel(val label: String, val tone: DesktopStatusTone, val icon: ImageVector, val detail: String? = null)` consumed by Monitor, Conversion, Settings, and shared cards.
- Produces `sealed interface DesktopContentState { data object Loading : DesktopContentState; data class Empty(val icon: ImageVector, val title: String, val subtitle: String) : DesktopContentState; data class Error(val title: String, val message: String, val retryLabel: String = "重试") : DesktopContentState }` and `@Composable fun DesktopStatePanel(state: DesktopContentState, modifier: Modifier = Modifier, onRetry: (() -> Unit)? = null, action: (@Composable () -> Unit)? = null)` for loading/empty/error/retry.
- Produces `enum class DesktopFeedbackTone { Info, Success, Warning, Error }` and updates `AppToastHost` to render tone/icon and preserve long error text; existing callers with `String?` remain source-compatible through a compatibility overload.

- [ ] **Step 1: Write failing pure tests**
  - In `DesktopStatusTest`, assert every tone has a stable label/icon contract, status colors resolve through `StatusColors`, and loading/empty/error states expose the expected retry/action semantics.
  - Extend `ThemeColorsTest` to assert both light/dark surface hierarchy, focused/selected accent visibility, and that the shared typography remains `DesktopFontFamily` with `tnum` for dynamic values.
  - Extend `NavigationAndAboutTest` to assert exactly the existing seven `NavItem` entries and no changed public labels.
- [ ] **Step 2: Run targeted tests and verify red**
  - Run `./gradlew :app:test --tests 'com.liverec.desktop.ui.components.DesktopStatusTest' --tests 'com.liverec.desktop.ui.theme.ThemeColorsTest' --tests 'com.liverec.desktop.ui.NavigationAndAboutTest'` with `JAVA_HOME=E:/AI/toolchain/jdk`.
  - Expected: new tests fail because the primitives/signatures do not exist yet; existing tests must still compile.
- [ ] **Step 3: Implement primitives and shell styling**
  - Add only missing semantic tokens to `Theme.kt`; route all new colors through `AppleColors`/`StatusColors` and preserve Microsoft YaHei UI/`TabularNumberStyle`.
  - Implement `DesktopPageHeader`, `DesktopStatusBadge`, `DesktopStatePanel`, and feedback severity without changing domain state or persistence.
  - Refactor `StudioWorkspace` to expose the shared header/content slots while preserving existing content slots and scroll ownership; page-specific call sites are owned by Tasks 2–5.
  - Update `MacSidebar`/`MacSidebarItem` in `MainWindow.kt` to keep the watermelon logo, seven entries, true badges (`Monitor`/`Conversion` only where their existing sources support them), labels, tooltips, selected/hover/focus states, and 190.dp baseline; do not alter player/editor navigation state.
  - Add a `ContextMenuArea`/tooltip only where current entity actions already exist; do not create fake actions.
- [ ] **Step 4: Run targeted tests and verify green**
  - Run the same targeted Gradle command; expected 0 failures.
  - Run `:app:test --tests 'com.liverec.desktop.ui.*TypographyTest'` to prove the shared typography refactor did not regress font paths.
- [ ] **Step 5: Inspect diff against contracts**
  - Confirm no Android, recorder, subtitle bridge, config codec, or model files changed; confirm no screen-local hex literals were introduced.

### Task 2: Monitor operational workbench and phase presentation

**Files:**
- Create: `app/src/main/kotlin/com/liverec/desktop/ui/screens/MonitorPresentation.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/screens/MonitorScreen.kt` (including the private `MacStreamerCard` entity card around the existing declaration)
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/screens/MonitorContextPanel.kt`
- Create: `app/src/test/kotlin/com/liverec/desktop/ui/screens/MonitorPresentationTest.kt`
- Modify: `app/src/test/kotlin/com/liverec/desktop/ui/StreamerBadgesTest.kt`

**Interfaces:**
- Produces `enum class MonitorUiStatus { Offline, Unknown, Checking, Recording, Queued, WatchOnly, Backoff, Dead }`.
- Produces `fun monitorUiStatus(phase: MonitorPhase, activeRecording: Boolean, roomStatus: RoomStatus): MonitorUiStatus`; `WAITING` maps to `Offline` only when `roomStatus.note == "未开播"`, otherwise it maps to `Unknown`, and an actual active session maps to `Recording`.
- Produces `fun monitorStatusModel(status: MonitorUiStatus, roomStatus: RoomStatus): DesktopStatusModel`, including `lastError`, `note`, and `rateLimited` in the detail without altering backend state.
- Produces `data class MonitorRowModel(val streamer: Streamer, val roomStatus: RoomStatus, val uiStatus: MonitorUiStatus, val activeRecording: Boolean, val searchableText: String)`; `searchableText` contains the streamer display name, room ID, and current `RoomDirectory` title/anchor values for that streamer's session key.
- Produces `fun stableMonitorRows(streamers: List<Streamer>, statuses: Map<String, RoomStatus>, activeSessionKeys: Set<String>, directoryTextByStreamerId: Map<String, String> = emptyMap()): List<MonitorRowModel>` preserving input/config order and never sorting by changing phase. A row is active if keys contain `streamer.sessionKey` or the existing legacy key `"${streamer.platform.name}:${streamer.roomId}"`.
- Produces `fun filterMonitorRows(rows: List<MonitorRowModel>, query: String, platform: PlatformId?, status: MonitorUiStatus?): List<MonitorRowModel>` with independent AND semantics.

- [ ] **Step 1: Write failing mapping/filter tests**
  - Pin all seven `MonitorPhase` values, including `WAITING` with `note == "未开播"` → `Offline` and any other `WAITING` note → `Unknown`; pin `BACKOFF`/`DEAD` as attention states, `QUEUED` as waiting-to-record, `WATCH_ONLY` as non-recording, `CHECKING` as checking, and an active recording session as `Recording` even if phase data lags.
  - Pin stable input order across phase changes, active-session matching by both current and legacy key, 50 names with suffix-only differences, platform/status/query AND intersection, and exact full-name detail lookup.
- [ ] **Step 2: Run `MonitorPresentationTest` to verify red**
  - Expected: missing functions or old ambiguous labels fail.
- [ ] **Step 3: Implement pure presentation layer**
  - Move the inline filter/status decisions out of `MonitorScreen` into the new functions; consume `MonitorPhase`, `RoomStatus.lastError`, `note`, `rateLimited`, and real active session keys only.
  - Do not modify `MonitorEngine`, `RoomStatus`, recording scheduling, or counters.
- [ ] **Step 4: Refactor the screen to stable rows + contextual details**
  - Replace the default grid with a responsive row list whose columns are identity/platform, status/detail, duration, write rate/size, and actions; preserve existing add/manual/check/sniffer/scheduler dialogs and right-click actions.
  - Keep a wide `MonitorContextPanel`; at compact widths use a focusable detail dialog/sheet with Escape returning to the exact trigger. The error/attention block must remain reachable at 980×640 and not disappear solely because a side panel is hidden.
  - Keep `PulsingIndicator` only for real recording and make reduced-motion remove animation, not text.
- [ ] **Step 5: Add semantics/geometry tests**
  - Use the existing Compose semantics/offscreen harness to assert row identity, status text, action labels, and no horizontal overflow at 980×640 logical fixture sizes.
- [ ] **Step 6: Run targeted monitor tests**
  - Run `MonitorPresentationTest`, `StreamerBadgesTest`, `DesktopStatusTest`, and the relevant existing UI tests; expected all pass.

### Task 3: Media library and export content views

**Files:**
- Create: `app/src/main/kotlin/com/liverec/desktop/ui/screens/MediaPresentation.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/screens/LibraryScreen.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/screens/ExportScreen.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/components/ThumbnailCache.kt` only if the existing thumbnail API cannot expose loading/error states
- Create: `app/src/test/kotlin/com/liverec/desktop/ui/screens/MediaPresentationTest.kt`
- Modify: `app/src/test/kotlin/com/liverec/desktop/ui/FileGroupsTest.kt` only for preserved grouping/filter behavior
- Modify: `app/src/test/kotlin/com/liverec/desktop/ui/components/ThumbnailCacheTest.kt` if loading/error states change

**Interfaces:**
- `enum class MediaViewMode { Grid, List }`.
- `enum class MediaLoadState { Loading, Ready, Empty, NoMatch, Error }`.
- `fun mediaLoadState(loaded: Boolean, error: Throwable?, itemCount: Int, query: String): MediaLoadState`; precedence is `Error` when `error != null`, then `Loading` when `!loaded`, then `NoMatch` when `itemCount == 0 && query.isNotBlank()`, then `Empty` when `itemCount == 0`, otherwise `Ready`.
- `fun toggleMediaView(current: MediaViewMode): MediaViewMode`; existing media actions remain callbacks owned by `LibraryScreen`/`ExportScreen` and are not generalized into a new task model.

- [ ] **Step 1: Write failing media state/view tests**
  - Pin loading versus empty versus scan-error, no-match, grid/list toggle, long Chinese labels, and preservation of selected room/session keys across view changes.
  - Pin that real thumbnail loading failure produces an explicit placeholder/retry, never a fake image or silent empty library.
- [ ] **Step 2: Run targeted tests to verify red**
  - Run `MediaPresentationTest`, `FileGroupsTest`, and `ThumbnailCacheTest`; expected new state tests fail before implementation.
- [ ] **Step 3: Implement the media view model/presentation functions**
  - Keep existing `RecordingStorage.sessions()`, `RoomDirectory`, `ExportLibrary`, `ThumbnailCache`, and playback callbacks; do not add a network image source.
  - Separate display properties (grid/list) from search/filter; preserve selected session and scroll state.
- [ ] **Step 4: Refactor `LibraryScreen`**
  - Keep the existing two-level streamer → day/session grouping and scroll state; add a responsive grid/list switch with full-name details, honest loading/error/empty/no-match panels, and context menus for existing playback/directory/danmaku/convert/subtitle/clip/delete actions.
  - Ensure destructive delete remains separate from task-history removal and every dialog names the exact session scope.
- [ ] **Step 5: Refactor `ExportScreen`**
  - Reuse the media visual language while keeping `ExportLibrary` as the source and its read-only behavior; add loading/error state, list/grid presentation only if the existing data supports it, and preserve playback/context-menu actions.
- [ ] **Step 6: Run media tests and inspect offscreen captures**
  - Run targeted tests plus the existing typography/scrollbar tests; capture light/dark 980×640 and 1.0/1.5 scenes for library/export and inspect for clipping/overlap.

### Task 4: Conversion queue, settings, about, and feedback semantics

**Files:**
- Create: `app/src/main/kotlin/com/liverec/desktop/ui/screens/ConversionPresentation.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/screens/ConversionScreen.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/screens/SettingsScreen.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/screens/AboutScreen.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/components/SubtitleSettings.kt` only for shared feedback/layout consumption
- Create: `app/src/test/kotlin/com/liverec/desktop/ui/screens/ConversionPresentationTest.kt`
- Modify: `app/src/test/kotlin/com/liverec/desktop/ui/screens/SettingsTabTest.kt`
- Modify: existing `SubtitleSettingsTest.kt` only where visual wrapper signatures change

**Interfaces:**
- Produces `enum class ConversionUiState { Empty, Queued, Running, Completed, Failed, Cancelled }` and `fun conversionUiState(task: ConvertTask?): ConversionUiState`, where null represents the empty queue.
- Produces `data class ConversionSummary(val total: Int, val queued: Int, val running: Int, val completed: Int, val failed: Int, val cancelled: Int)`; counts are derived only from `ConversionController.tasks` and do not imply file/session ownership.
- Produces `fun conversionSummary(tasks: List<ConvertTask>): ConversionSummary`.
- `fun canClearConversionHistory(tasks: List<ConvertTask>): Boolean` must include completed, failed, and cancelled history without deleting output files.
- Consumes Task 1's `com.liverec.desktop.ui.components.FeedbackMessage(val tone: DesktopFeedbackTone, val text: String, val persistent: Boolean = false)` and `AppFeedbackToastHost(feedback: FeedbackMessage?, onDismiss: () -> Unit, modifier: Modifier = Modifier, autoHideMillis: Long = 3_000L)`; do not duplicate the model in screens or reintroduce a nullable overload ambiguity. Errors requiring explicit dismissal/retry use persistent feedback.

- [ ] **Step 1: Write failing conversion/feedback tests**
  - Pin cancelled-only history exposes “清空已结束”; clear history never maps to file/session deletion; retry/cancel actions map to the existing controller IDs and modes.
  - Pin all seven `SettingsTab` entries and AI tab remains a no-side-effect coming-soon state.
  - Pin error feedback retains its message until close/action rather than auto-hiding as a green info toast.
- [ ] **Step 2: Run targeted tests to verify red**
  - Run `ConversionPresentationTest`, `SettingsTabTest`, `SubtitleSettingsTest`, and `AiHighlightsComingSoonTest`; expected new conversion/feedback tests fail initially.
- [ ] **Step 3: Implement conversion presentation and screen refactor**
  - Keep `ConversionController.tasks`, `cancel`, `cancelAll`, `remove`, `enqueue`, `openDirectory`, and playback output callbacks unchanged.
  - Expose exact phase labels, progress/messages, failure reason, retry/cancel, and history removal; keep concurrency selector and the real “unlimited” value.
- [ ] **Step 4: Refactor settings/about feedback without changing config keys**
  - Keep seven categories, config save/apply timing, credential masking, subtitle capability/hash checks, model snapshot behavior, update checker, logs, and About content.
  - Replace ad hoc section spacing with shared page/header/state primitives; make compact settings navigation keyboard reachable and keep log readability in both themes.
  - Use persistent inline feedback for actionable failures and the severity toast for transient confirmations; do not change network behavior.
- [ ] **Step 5: Run targeted tests and typography matrix**
  - Run the task tests plus all current typography tests in light/dark ×1.0/1.5; expected no failures.

### Task 5: Preserve and polish editor/player workspace interactions

**Files:**
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/screens/EditingScreen.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/screens/ClipEditorScreen.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/editing/TimelineView.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/player/PlayerScreen.kt`
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/player/ClipPicker.kt` only where action labeling/tooltip is needed
- Modify: `app/src/test/kotlin/com/liverec/desktop/ui/editing/EditorShortcutsTest.kt`
- Modify: `app/src/test/kotlin/com/liverec/desktop/ui/editing/PanelWeightsTest.kt`
- Modify: relevant `ClipPickStateTest.kt`, `TimelineGeometryTest.kt`, `TimelineScrollGeometryTest.kt`, and `LatestScrubQueueTest.kt` only if APIs move

**Interfaces:**
- Preserve existing `EditorShortcut.resolve(key, ctrl, shift, textEditing): EditorShortcut?`, `shiftWeights(...)`, `clampStageFraction(...)`, timeline geometry functions, player state models, and `MainWindow` playback callback signatures.

- [ ] **Step 1: Write regression tests before visual changes**
  - Add semantics/focus checks for timeline magnet/fit controls and pure icon tooltips; retain Space/Delete/text-entry assertions and panel weight/timeline minimum-height invariants.
- [ ] **Step 2: Run editor/player targeted tests to verify baseline**
  - Run `EditorShortcutsTest`, `PanelWeightsTest`, `ClipPickStateTest`, `TimelineGeometryTest`, `TimelineScrollGeometryTest`, `LatestScrubQueueTest`; capture baseline output before refactor.
- [ ] **Step 3: Apply limited visual consistency changes**
  - Use shared PageHeader/status/tooltip primitives in the project list only; do not replace the full editor with a table or remove its weighted resizable panes/timeline.
  - Give pointer-only controls keyboard/click semantics and Tooltip text; keep editor root focus and `EditorShortcut` behavior unchanged.
  - Standardize player icon control tooltips/focus labels and preserve speed, AB, bookmarks, transforms, subtitle, danmaku, filters, sleep timer, full-screen and overlay return behavior.
- [ ] **Step 4: Run editor/player tests and inspect compact captures**
  - Run the targeted tests and offscreen captures at 980×640 equivalent; expected timeline remains usable and no shortcut regression appears.

### Task 6: Integrated regression, native acceptance, and delivery evidence

**Files:**
- Create: `.superpowers/sdd/2026-11-21-liverec-desktop-ui-redesign/acceptance-charter.json`
- Create: `.superpowers/sdd/2026-11-21-liverec-desktop-ui-redesign/native-acceptance.py`
- Create: `.superpowers/sdd/2026-11-21-liverec-desktop-ui-redesign/acceptance-report.json`
- Modify only if needed: `app/src/test/kotlin/...` files from Tasks 1–5; no new product behavior in the acceptance harness

**Interfaces:**
- `native-acceptance.py` consumes the packaged EXE path and an isolated profile/output directory; it must launch only the tested child tree on a private desktop, attach a kill-on-close job before resume, and never touch the existing user process.
- `acceptance-report.json` records artifact/JAR provenance, test counts, viewport/theme/scale cells, exercised routes/actions, screenshots, process cleanup, and explicit unverified boundaries.

- [ ] **Step 1: Run full automated regression before packaging**
  - Run `JAVA_HOME=E:/AI/toolchain/jdk ./gradlew :app:test --rerun-tasks --no-build-cache` (PowerShell equivalent may set `$env:JAVA_HOME`) and record test count/failures; expected the existing full suite plus new tests pass.
- [ ] **Step 2: Build the desktop JAR/package without overwriting prior deliveries**
  - Run `:app:packageUberJarForCurrentOS` and, if delivery is requested in the execution phase, create a new timestamped package directory; do not replace historical ZIP/JARs.
  - Verify class origins/provenance and package hashes before launching.
- [ ] **Step 3: Execute native acceptance matrix**
  - Use an isolated profile and private desktop with the actual modified native EXE; test light/dark, simulated 1.0/1.5 scale, minimum 980×640, default window, and main routes: monitor (0/1/50 fixtures where safely injectable), library grid/list/empty/error, export, conversion states, settings categories, About, editor list/workspace, player overlay/back.
  - Exercise keyboard Tab/Enter/Escape, tooltips, context menus through app-local semantics or local component dispatch—not physical input—and verify exact focus restoration, stable row identity, no horizontal clipping, labels/status/action scopes, and player/editor context preservation.
  - Do not enable real online recording, real credentials, external translation network, or production recording paths; classify GPU/software renderer and simulated DPI honestly.
- [ ] **Step 4: Inspect screenshots/logs and repair only evidenced failures**
  - Read every captured critical-state screenshot; check hierarchy, contrast, Chinese/Latin/digit mixing, long-name fit, empty/error/loading/running/disabled states, and accidental duplicate counts. If a failure is found, return to the owning task, add a regression test, repair minimally, and rerun the same cell.
- [ ] **Step 5: Run final full regression and workspace/package guards**
  - Re-run the full test command, `git diff --check`, package byte/hash checks, full isolated-profile inventory comparison, and process-tree cleanup checks. Expected: 0 test failures, no unplanned product files, no remaining acceptance processes, and explicit list of unverified GPU/real-network/long-duration boundaries.
- [ ] **Step 6: Report delivery without commit/push unless explicitly requested**
  - Provide source/package paths, test count, native matrix, repaired findings, and unverified scope; do not claim full production reliability from UI acceptance.

## Execution order

1. Task 1 shared primitives/shell.
2. Task 2 monitor; review its pure mapping and native compact geometry before Task 3.
3. Task 3 library/export.
4. Task 4 conversion/settings/about.
5. Task 5 editor/player preservation.
6. Task 6 integrated regression and native acceptance.

Tasks 2–4 share the Task 1 primitives but own separate domain presentation functions. They may be delegated one at a time after Task 1; do not run edits to the same screen concurrently. Every task ends with its targeted tests before the next task begins.

## 执行与保存记录（2026-11-22）

- Tasks 1–5 已实现，Task 6 只在明确验收范围内完成；上面的原始复选框是计划清单，不冒充全部原生矩阵都已执行。
- 代理传输多次 502/EOF 后，后续实现改为主会话 TDD；最终另由新上下文独立审查。审查指出的媒体筛选绕过、全直播筛选遗漏实际录制会话、原生房间身份缺失均有 RED→GREEN 修复。
- 共享媒体控件落在新增 `MediaViewControls.kt`；分隔条/播放器控件的实际修改点是 `EditorSplitter.kt` 和 `PlayerControls.kt`，没有为了凑文件清单改动正确的根快捷键与播放器状态逻辑。
- 用户预览后要求移除剪辑页重复的成片区域，新增 `EditingScreenTest` 验证草稿仍可达、导出文件字节不变；专用「导出作品」页不变。
- 用户随后要求对当前 UI 进行小幅度细节优化（不推倒重做布局）：新增 `WindowsWindowTheme.kt` 同步 Windows 原生深/浅色标题栏；中性化深浅主题底色并保持对比度排序；修复 `980×640` 最小窗口下主侧栏底部裁切与设置页二级导航过早折叠；收敛媒体无封面遮罩、时间戳胶囊、设置/关于页 Material 按钮尺寸与草稿卡操作按钮样式；同时修复此前记录的 `DesktopStatus` 680 dp 宽度修饰符顺序与侧栏 `selected` 无障碍语义两项小问题。
- 本机验收记录：006 的七个页面、深浅主题与模拟 1.0/1.5 密度由 `acceptance-report.json` 记录；007 去重补充由 `film-dedup-report.json` 记录；009 细节精修（全量 110 套件 614 项测试全通 + 深浅主题各 22 张私有桌面原生实拍截图）由 `ui-polish-report.json` 与 `save-result.json` 记录。原生实测 `SOFTWARE_FAST`，Windows 保持 DPI 144；不能把 Java 模拟尺度说成系统 DPI 验收。
- 完整原生播放/剪辑操作、GPU、真实 DPI 切换、真实网络与长时录制，以及原生 FFmpeg 缩略图生成仍未验。
- 日志、截图、Java/Python 外部验收驱动和候选包均保留在本机 `.superpowers/sdd/2026-11-21-liverec-desktop-ui-redesign/`，不进入源码提交；配置/密钥和 `.claude/settings.local.json` 同样不提交。保存仅包含本地源码提交与记忆更新，不推送、不重写已有包的构建来源。
