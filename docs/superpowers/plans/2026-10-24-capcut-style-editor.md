# 剪映式剪辑页 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把剪辑专区重做成剪映专业版的骨架：左侧素材库、中间预览、右侧属性、底部通栏等比时间线，素材可拖到轨道，片段可拖动换位与拖端裁剪。

**Architecture:** 数据模型与导出链路完全不动，只重做表现层与交互层。所有时间线算术抽成无 Compose 依赖的纯函数（`TimelineEdits`、`TimelineMetrics`），先在 JVM 上测死边界，再让 Compose 组件只做「把手势翻译成一次纯函数调用」。编辑页整窗铺满并套局部深色 `MaterialTheme`。

**Tech Stack:** Kotlin 2.0.21 / Compose Multiplatform Desktop / Material3 / JUnit4（项目现有基建，测试源集没有 kotlin-test 依赖）

**Spec:** `docs/superpowers/specs/2026-10-24-capcut-style-editor-design.md`

## Global Constraints

- 构建必须显式带 JDK：`export JAVA_HOME="E:/AI/toolchain/jdk" && ./gradlew <task>`（本机无全局 JDK）
- 应用运行中跑 `compileKotlin --rerun-tasks` 会报**假的** IR lowering 错误；先杀 `javaw` 进程再编译
- 单测基线：`./gradlew test` 当前 192 passed，任何任务结束都必须是 **192 + 新增，0 失败 0 跳过**
- 时间线算术一律复用 `splitSegment` / `reorderSegments` / `deleteSegment` / `resolvePlayheadSegment` / `totalDurationMs`，不另起一套
- 动态数字（时间码、时长、像素每秒）必须带等宽数字（`fontFeatureSettings = "tnum"`，项目内 `TabularNumberStyle`）
- 颜色只从 `EditorColors` 取，Screen / 组件里**禁止**写字面十六进制色值（AGENTS.md §5.1）
- 图片最短 1 秒（`ClipProject.MIN_STILL_MILLIS`）、最长 10 分钟（`MAX_STILL_MILLIS`）；视频最短 100 ms
- 裁剪不 ffprobe 素材真实长度（`sanitizeClipSegment` 本来就不校验，导出层负责截断）
- 一次拖拽 = 一条撤销记录：拖动开始时压一次快照，拖动中只改状态，松手才允许落盘
- 窗口最小 980x640；编辑页整窗铺满（不画左侧 200dp 导航栏）

## Review Focus

1. **空项目**（0 段）：标尺、播放头、适配缩放、分割按钮都不得崩溃或出现 NaN 宽度；拖入第一张素材必须成为第 1 段。
2. **播放头正好等于总时长**：在末帧点「分割」必须被拒绝（`splitSegment` 返回 null），不能产生 0 毫秒残段后落盘。
3. **极短片段**：0.5 秒的段在最小缩放（4 px/s）下只有 2 px 宽，点击选中与拖右边缘仍必须能命中——命中区不参与等比缩放。
4. **拖拽途中时间线被外部改变**（撤销、删除、500 ms 落盘后回读替换了 project）：手势闭包必须读最新状态，否则用旧下标会抛 IndexOutOfBounds。
5. **窗口缩到 980x640**：三栏不得出现负宽度或把时间线挤没；文件选择器取消（返回 null）时不得在项目里留下半截素材。

---

## 文件结构

**新增**

| 文件 | 职责 |
| --- | --- |
| `app/src/main/kotlin/com/liverec/desktop/editing/TimelineEdits.kt` | 插入与裁剪的纯函数（不依赖 Compose） |
| `app/src/main/kotlin/com/liverec/desktop/ui/editing/TimelineMetrics.kt` | 缩放映射、刻度步长、像素↔毫秒、吸附、时间码格式化 |
| `app/src/main/kotlin/com/liverec/desktop/ui/editing/ClipMaterialCatalog.kt` | 三个标签的素材数据源 + 「已添加」判定 |
| `app/src/main/kotlin/com/liverec/desktop/ui/editing/CoverFrames.kt` | 封面帧懒加载与缓存（录制场次 / 项目 media / 片段缩略图） |
| `app/src/main/kotlin/com/liverec/desktop/ui/editing/MaterialLibraryPanel.kt` | 左栏素材库（标签 + 网格 + 拖出） |
| `app/src/main/kotlin/com/liverec/desktop/ui/editing/PreviewPanel.kt` | 中栏预览（16:9 封面帧 + 时间码 + 播放键） |
| `app/src/main/kotlin/com/liverec/desktop/ui/editing/InspectorPanel.kt` | 右栏属性（段参数 + 跳转/删除 + 图片时长） |
| `app/src/main/kotlin/com/liverec/desktop/ui/editing/TimelineView.kt` | 通栏时间线（工具条 + 标尺 + 播放头 + 轨道 + 手势） |
| `app/src/main/kotlin/com/liverec/desktop/ui/theme/EditorColors.kt` | 编辑页深色 token + `EditorTheme` 局部包裹（同包内已有 `TabularNumberStyle`） |

**修改**

| 文件 | 改动 |
| --- | --- |
| `editing/EditingLogic.kt:130-145` | `UndoStack` 增加 redo，`pop()` 换成 `undo(current)` / `redo(current)` |
| `ui/screens/ClipEditorScreen.kt` | 整体重写为三栏 + 时间线的组装层，保留加载/防抖/撤销/导出逻辑 |
| `ui/MainWindow.kt:94-170` | 编辑态在 `Row` 之前提前 return，整窗渲染 `ClipEditorScreen` |

**删除**

- `ui/components/ClipTimeline.kt`（被 `TimelineView.kt` 取代）
- `ui/components/ClipMaterialPickerDialog.kt`（被 `MaterialLibraryPanel.kt` 取代）

**测试**

| 文件 | 覆盖 |
| --- | --- |
| `app/src/test/kotlin/com/liverec/desktop/editing/TimelineEditsTest.kt` | 插入位置、拆分插入、裁剪边界 |
| `app/src/test/kotlin/com/liverec/desktop/editing/EditingLogicTest.kt` | 改造成 undo/redo 语义 |
| `app/src/test/kotlin/com/liverec/desktop/ui/editing/TimelineMetricsTest.kt` | 缩放、刻度、换算、吸附 |
| `app/src/test/kotlin/com/liverec/desktop/ui/editing/ClipMaterialCatalogTest.kt` | 文件分类、已添加判定、场次映射 |

---

### Task 1: UndoStack 支持重做

**Files:**
- Modify: `app/src/main/kotlin/com/liverec/desktop/editing/EditingLogic.kt:124-145`
- Test: `app/src/test/kotlin/com/liverec/desktop/editing/EditingLogicTest.kt:120-140`

**Interfaces:**
- Consumes: 无
- Produces: `UndoStack<T>(capacity: Int = 20)`，成员 `canUndo: Boolean`、`canRedo: Boolean`、`push(value: T)`、`undo(current: T): T?`、`redo(current: T): T?`、`reset()`

- [ ] **Step 1: 改写现有两条 UndoStack 测试为 undo/redo 语义**

把 `EditingLogicTest.kt` 里用 `pop()` 的两条替换成：

```kotlin
@Test
fun `UndoStack undo redo 往返`() {
    val stack = UndoStack<String>(capacity = 3)
    stack.push("a")
    stack.push("b")
    assertEquals("b", stack.undo("c"))
    assertEquals("c", stack.redo("b"))
    assertEquals("b", stack.undo("c"))
    assertEquals("a", stack.undo("b"))
    assertNull(stack.undo("a"))
}

@Test
fun `UndoStack push 清空 redo`() {
    val stack = UndoStack<Int>(capacity = 3)
    stack.push(1)
    assertEquals(1, stack.undo(2))
    assertTrue(stack.canRedo)
    stack.push(1)
    assertFalse(stack.canRedo)
    assertNull(stack.redo(2))
}

@Test
fun `UndoStack 超容量丢最早的`() {
    val stack = UndoStack<Int>(capacity = 3)
    stack.push(3); stack.push(4); stack.push(5)
    assertEquals(5, stack.undo(6))
    assertEquals(4, stack.undo(5))
    assertEquals(3, stack.undo(4))
    assertNull(stack.undo(3))
}

@Test
fun `UndoStack reset 清空两个栈`() {
    val stack = UndoStack<String>()
    stack.push("a")
    stack.undo("b")
    stack.reset()
    assertFalse(stack.canUndo)
    assertFalse(stack.canRedo)
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `export JAVA_HOME="E:/AI/toolchain/jdk" && ./gradlew test --tests "com.liverec.desktop.editing.EditingLogicTest"`
Expected: 编译失败，`undo(T)` / `redo(T)` / `canRedo` 未定义。

- [ ] **Step 3: 实现**

```kotlin
class UndoStack<T>(private val capacity: Int = 20) {
    private val items = ArrayDeque<T>()
    private val redoItems = ArrayDeque<T>()

    val canUndo: Boolean get() = items.isNotEmpty()
    val canRedo: Boolean get() = redoItems.isNotEmpty()

    fun push(value: T) {
        items.addLast(value)
        while (items.size > capacity) items.removeFirst()
        redoItems.clear()
    }

    fun undo(current: T): T? {
        val previous = items.removeLastOrNull() ?: return null
        redoItems.addLast(current)
        while (redoItems.size > capacity) redoItems.removeFirst()
        return previous
    }

    fun redo(current: T): T? {
        val next = redoItems.removeLastOrNull() ?: return null
        items.addLast(current)
        while (items.size > capacity) items.removeFirst()
        return next
    }

    fun reset() {
        items.clear()
        redoItems.clear()
    }
}
```

- [ ] **Step 4: 运行测试确认通过**

Run: `export JAVA_HOME="E:/AI/toolchain/jdk" && ./gradlew test --tests "com.liverec.desktop.editing.EditingLogicTest"`
Expected: PASS（本文件 4 条 UndoStack + 其余全部通过）

- [ ] **Step 5: 提交**

```bash
git add app/src/main/kotlin/com/liverec/desktop/editing/EditingLogic.kt app/src/test/kotlin/com/liverec/desktop/editing/EditingLogicTest.kt
git commit -m "feat(editing): 撤销栈加 redo —— 剪映工具条要有重做键，而快照式撤销的反向就是另一摞快照"
```

---

### Task 2: 时间线插入与裁剪的纯函数

**Files:**
- Create: `app/src/main/kotlin/com/liverec/desktop/editing/TimelineEdits.kt`
- Test: `app/src/test/kotlin/com/liverec/desktop/editing/TimelineEditsTest.kt`

**Interfaces:**
- Consumes: `splitSegment`、`totalDurationMs`、`ClipProject.MIN_STILL_MILLIS`、`ClipProject.MAX_STILL_MILLIS`
- Produces:
  - `enum class TrimEdge { LEFT, RIGHT }`
  - `data class DropResult(val segments: List<ClipSegment>, val insertedIndex: Int)`
  - `fun insertAtTime(segments: List<ClipSegment>, timeMs: Long, segment: ClipSegment): DropResult`
  - `fun resizeSegment(segment: ClipSegment, edge: TrimEdge, deltaMillis: Long): ClipSegment`
  - `const val MIN_VIDEO_MILLIS: Long = 100L`（放在 `TimelineEdits.kt` 顶层）

- [ ] **Step 1: 写失败测试**

```kotlin
package com.liverec.desktop.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineEditsTest {
    private val source = ClipSource.session("bilibili_1/20260101_000000")
    private fun video(start: Long, end: Long) = ClipSegment.Video(source, start, end)
    private fun still(duration: Long) = ClipSegment.Still(source, duration)

    @Test
    fun `插入到空时间线成为第一段`() {
        val result = insertAtTime(emptyList(), 0L, video(0, 8000))
        assertEquals(1, result.segments.size)
        assertEquals(0, result.insertedIndex)
    }

    @Test
    fun `插入到两段之间按边界落入`() {
        val list = listOf(video(0, 8000), video(8000, 16000))
        val result = insertAtTime(list, 8000L, video(0, 1000))
        assertEquals(3, result.segments.size)
        assertEquals(1, result.insertedIndex)
    }

    @Test
    fun `插入到片段中间会先拆开再插入`() {
        val list = listOf(video(0, 8000))
        val result = insertAtTime(list, 4000L, video(0, 1000))
        assertEquals(3, result.segments.size)
        assertEquals(1, result.insertedIndex)
        assertEquals(4000L, (result.segments[0] as ClipSegment.Video).outMillis)
        assertEquals(4000L, (result.segments[2] as ClipSegment.Video).inMillis)
    }

    @Test
    fun `插入点太靠近边缘时退回到边界`() {
        // 落点距段首只有 50ms，拆开会留下短于 MIN_VIDEO_MILLIS 的残段 —— 退回到段首
        val list = listOf(video(0, 8000))
        val result = insertAtTime(list, 50L, video(0, 1000))
        assertEquals(2, result.segments.size)
        assertEquals(0, result.insertedIndex)
    }

    @Test
    fun `图片拆不开时退回到边界`() {
        val list = listOf(still(3000))
        val result = insertAtTime(list, 500L, video(0, 1000))
        assertEquals(2, result.segments.size)
        assertEquals(0, result.insertedIndex)
        assertEquals(3000L, result.segments[1].durationMillis)
    }

    @Test
    fun `插入超过总时长时追加到末尾`() {
        val list = listOf(video(0, 8000))
        val result = insertAtTime(list, 99_000L, video(0, 1000))
        assertEquals(2, result.segments.size)
        assertEquals(1, result.insertedIndex)
    }

    @Test
    fun `插入到播放头等于总时长时追加而不是分割`() {
        val list = listOf(video(0, 8000))
        val result = insertAtTime(list, 8000L, video(0, 1000))
        assertEquals(2, result.segments.size)
        assertEquals(8000L, (result.segments[0] as ClipSegment.Video).outMillis)
    }

    @Test
    fun `视频右边缘外扩`() {
        val resized = resizeSegment(video(2000, 8000), TrimEdge.RIGHT, 3000L)
        assertEquals(2000L, (resized as ClipSegment.Video).inMillis)
        assertEquals(11_000L, resized.outMillis)
    }

    @Test
    fun `视频左边缘夹在素材零点`() {
        val resized = resizeSegment(video(2000, 8000), TrimEdge.LEFT, -5000L) as ClipSegment.Video
        assertEquals(0L, resized.inMillis)
    }

    @Test
    fun `视频最短 100 毫秒`() {
        val resized = resizeSegment(video(2000, 8000), TrimEdge.LEFT, 9000L) as ClipSegment.Video
        assertEquals(7900L, resized.inMillis)
        assertEquals(100L, resized.durationMillis)
    }

    @Test
    fun `图片最短 1 秒最长 10 分钟`() {
        assertEquals(1000L, resizeSegment(still(3000), TrimEdge.RIGHT, -9000L).durationMillis)
        assertEquals(600_000L, resizeSegment(still(3000), TrimEdge.RIGHT, 9_000_000L).durationMillis)
        assertEquals(1000L, resizeSegment(still(3000), TrimEdge.LEFT, 9000L).durationMillis)
    }

    @Test
    fun `裁剪保留片段 id`() {
        val original = video(2000, 8000)
        val resized = resizeSegment(original, TrimEdge.RIGHT, 1000L)
        assertEquals(original.id, resized.id)
        assertTrue(resized.durationMillis > original.durationMillis)
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `export JAVA_HOME="E:/AI/toolchain/jdk" && ./gradlew test --tests "com.liverec.desktop.editing.TimelineEditsTest"`
Expected: 编译失败，`insertAtTime` / `resizeSegment` / `TrimEdge` 未定义。

- [ ] **Step 3: 实现 `TimelineEdits.kt`**

`insertAtTime`：`timeMs <= 0` 插到 0；`timeMs >= totalDurationMs` 插到末尾。否则定位所在段，算出相对偏移；视频要求拆分后**两半都 ≥ `MIN_VIDEO_MILLIS`**，图片交给 `splitSegment` 自己的 1 秒守卫——任一条不满足就按「偏移 < 该段时长的一半插在 i，否则 i + 1」退回边界（即「拆不开就退到最近边界」）。能拆则用 `[first, segment, second]` 替换该段、`insertedIndex = i + 1`。

`resizeSegment`：视频 `RIGHT` 改 `endMillis`（下限 `start + MIN_VIDEO_MILLIS`），`LEFT` 改 `startMillis`（夹 `0 .. end - MIN_VIDEO_MILLIS`）；图片 `RIGHT` 改 `duration + delta`、`LEFT` 改 `duration - delta`，都夹进 `MIN_STILL_MILLIS .. MAX_STILL_MILLIS`。两个变体都保留 `id` 与 `source`，返回新实例。

- [ ] **Step 4: 运行测试确认通过**

Run: `export JAVA_HOME="E:/AI/toolchain/jdk" && ./gradlew test --tests "com.liverec.desktop.editing.TimelineEditsTest"`
Expected: PASS（12 条）

- [ ] **Step 5: 提交**

```bash
git add app/src/main/kotlin/com/liverec/desktop/editing/TimelineEdits.kt app/src/test/kotlin/com/liverec/desktop/editing/TimelineEditsTest.kt
git commit -m "feat(editing): 时间线插入与裁剪的纯函数 —— 拖素材落点拆分、拖两端改范围，边界全部在 JVM 上钉死"
```

---

### Task 3: TimelineMetrics 像素数学

**Files:**
- Create: `app/src/main/kotlin/com/liverec/desktop/ui/editing/TimelineMetrics.kt`
- Test: `app/src/test/kotlin/com/liverec/desktop/ui/editing/TimelineMetricsTest.kt`

**Interfaces:**
- Consumes: 无
- Produces: `object TimelineMetrics`，常量 `MIN_PX_PER_SECOND = 4f`、`MAX_PX_PER_SECOND = 160f`、`DEFAULT_PX_PER_SECOND = 24f`、`SNAP_THRESHOLD_PX = 6f`、`MIN_HIT_WIDTH_DP = 14f`；函数 `pxPerSecondForZoom(zoom: Float): Float`、`zoomForPxPerSecond(pxPerSecond: Float): Float`、`fitPxPerSecond(totalMillis: Long, viewportPx: Float): Float`、`rulerStepSeconds(pxPerSecond: Float): Int`、`xForTime(timeMs: Long, pxPerSecond: Float): Float`、`timeForX(xPx: Float, pxPerSecond: Float): Long`、`snapTime(timeMs: Long, candidates: List<Long>, pxPerSecond: Float, thresholdPx: Float = SNAP_THRESHOLD_PX): Long`、`formatRulerLabel(timeMs: Long): String`

- [ ] **Step 1: 写失败测试**

```kotlin
package com.liverec.desktop.ui.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineMetricsTest {
    @Test
    fun `缩放两端夹在 4 与 160`() {
        assertEquals(4f, TimelineMetrics.pxPerSecondForZoom(0f))
        assertEquals(160f, TimelineMetrics.pxPerSecondForZoom(1f))
        assertEquals(80f, TimelineMetrics.pxPerSecondForZoom(2f)) // 超界夹住
    }

    @Test
    fun `缩放映射可逆`() {
        for (px in listOf(4f, 12f, 24f, 60f, 160f)) {
            val zoom = TimelineMetrics.zoomForPxPerSecond(px)
            assertEquals(px, TimelineMetrics.pxPerSecondForZoom(zoom), 0.01f)
        }
    }

    @Test
    fun `默认缩放对应 24 像素每秒`() {
        val zoom = TimelineMetrics.zoomForPxPerSecond(TimelineMetrics.DEFAULT_PX_PER_SECOND)
        assertEquals(24f, TimelineMetrics.pxPerSecondForZoom(zoom), 0.01f)
    }

    @Test
    fun `适配把总时长铺满可视宽度`() {
        assertEquals(50f, TimelineMetrics.fitPxPerSecond(20_000L, 1000f), 0.01f)
        assertEquals(TimelineMetrics.MIN_PX_PER_SECOND, TimelineMetrics.fitPxPerSecond(600_000L, 1000f))
        assertEquals(160f, TimelineMetrics.fitPxPerSecond(1000L, 1000f))
    }

    @Test
    fun `空项目适配回默认值`() {
        assertEquals(TimelineMetrics.DEFAULT_PX_PER_SECOND, TimelineMetrics.fitPxPerSecond(0L, 1000f))
    }

    @Test
    fun `刻度步长随密度变大`() {
        assertEquals(1, TimelineMetrics.rulerStepSeconds(160f))
        assertEquals(5, TimelineMetrics.rulerStepSeconds(24f))
        assertEquals(10, TimelineMetrics.rulerStepSeconds(10f))
        assertEquals(30, TimelineMetrics.rulerStepSeconds(4f))
    }

    @Test
    fun `像素与毫秒互为逆运算`() {
        assertEquals(120f, TimelineMetrics.xForTime(5_000L, 24f))
        assertEquals(5_000L, TimelineMetrics.timeForX(120f, 24f))
    }

    @Test
    fun `负坐标夹到零`() {
        assertEquals(0L, TimelineMetrics.timeForX(-40f, 24f))
        assertEquals(0f, TimelineMetrics.xForTime(-100L, 24f))
    }

    @Test
    fun `吸附命中阈值内的最近边界`() {
        val candidates = listOf(0L, 8_000L, 16_000L)
        // 24px/s 下 6px ≈ 250ms
        assertEquals(8_000L, TimelineMetrics.snapTime(8_100L, candidates, 24f))
        assertEquals(8_000L, TimelineMetrics.snapTime(7_900L, candidates, 24f))
    }

    @Test
    fun `超出阈值不吸附`() {
        val candidates = listOf(0L, 8_000L)
        assertEquals(7_000L, TimelineMetrics.snapTime(7_000L, candidates, 24f))
    }

    @Test
    fun `吸附结果不为负`() {
        assertEquals(0L, TimelineMetrics.snapTime(50L, listOf(-500L), 24f))
    }

    @Test
    fun `时间码按分秒格式化`() {
        assertEquals("00:00", TimelineMetrics.formatRulerLabel(0L))
        assertEquals("01:05", TimelineMetrics.formatRulerLabel(65_000L))
        assertEquals("90:00", TimelineMetrics.formatRulerLabel(5_400_000L))
    }

    @Test
    fun `半秒片段在最小缩放下仍有正宽度`() {
        val width = TimelineMetrics.xForTime(500L, TimelineMetrics.MIN_PX_PER_SECOND)
        assertTrue(width > 0f)
        assertTrue(TimelineMetrics.MIN_HIT_WIDTH_DP >= 8f)
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `export JAVA_HOME="E:/AI/toolchain/jdk" && ./gradlew test --tests "com.liverec.desktop.ui.editing.TimelineMetricsTest"`
Expected: 编译失败，`TimelineMetrics` 未定义。

- [ ] **Step 3: 实现**

缩放走对数映射：`px = MIN * (MAX/MIN)^zoom`，`zoom` 夹 `0..1`；反函数 `zoom = ln(px/MIN) / ln(MAX/MIN)`。`fitPxPerSecond` 总时长为 0 返回默认值，否则 `viewportPx / seconds` 夹进范围。`rulerStepSeconds` 在 `1,2,5,10,30,60` 里取第一个满足 `step * pxPerSecond >= 60f` 的，都不满足用 60。`formatRulerLabel` 用 `%02d:%02d`（分钟可超两位）。`snapTime` 取像素距离最近且在阈值内的候选，结果 `coerceAtLeast(0)`。

- [ ] **Step 4: 运行测试确认通过**

Run: `export JAVA_HOME="E:/AI/toolchain/jdk" && ./gradlew test --tests "com.liverec.desktop.ui.editing.TimelineMetricsTest"`
Expected: PASS（13 条）

- [ ] **Step 5: 提交**

```bash
git add app/src/main/kotlin/com/liverec/desktop/ui/editing/TimelineMetrics.kt app/src/test/kotlin/com/liverec/desktop/ui/editing/TimelineMetricsTest.kt
git commit -m "feat(editing): 时间线像素数学 —— 对数缩放、自适应刻度、毫秒像素互转与磁吸，纯函数便于钉边界"
```

---

### Task 4: 编辑页深色 token

**Files:**
- Create: `app/src/main/kotlin/com/liverec/desktop/ui/theme/EditorColors.kt`（package `com.liverec.desktop.ui.theme`）

**Interfaces:**
- Consumes: 无
- Produces: `object EditorColors`，`Color` 属性 `Background`、`Panel`、`Raised`、`Track`、`ClipBase`、`ClipStroke`、`Accent`、`TextPrimary`、`TextSecondary`、`Playhead`、`Divider`、`Danger`；以及 `@Composable fun EditorTheme(content: @Composable () -> Unit)`、`val EditorNumberStyle: TextStyle`

- [ ] **Step 1: 写文件**

```kotlin
object EditorColors {
    val Background = Color(0xFF1B1B1F)
    val Panel = Color(0xFF242428)
    val Raised = Color(0xFF2B2B31)
    val Track = Color(0xFF202024)
    val ClipBase = Color(0xFF2B3A3A)
    val ClipStroke = Color(0xFF34C759)
    val Accent = Color(0xFF34C759)
    val TextPrimary = Color(0xFFE5E5EA)
    val TextSecondary = Color(0xFF9A9AA2)
    val Playhead = Color(0xFFFF3B30)
    val Divider = Color(0xFF32323A)
    val Danger = Color(0xFFFF453A)
}

@Composable
fun EditorTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = EditorColors.Accent,
            background = EditorColors.Background,
            surface = EditorColors.Panel,
            surfaceVariant = EditorColors.Raised,
            onSurface = EditorColors.TextPrimary,
            onBackground = EditorColors.TextPrimary,
            onSurfaceVariant = EditorColors.TextSecondary,
            outline = EditorColors.Divider,
        ),
        content = content,
    )
}
```

`EditorNumberStyle` 复用项目已有的等宽数字做法（查 `TabularNumberStyle` 的定义并调用它，不要另写 `fontFeatureSettings`）。

- [ ] **Step 2: 编译**

Run: `export JAVA_HOME="E:/AI/toolchain/jdk" && ./gradlew compileKotlin`
Expected: BUILD SUCCESSFUL

- [ ] **Step 3: 提交**

```bash
git add app/src/main/kotlin/com/liverec/desktop/ui/theme/EditorColors.kt
git commit -m "feat(editing): 编辑页深色 token 与局部主题 —— 只包住剪辑工作台，其他页面仍是原主题"
```

---

### Task 5: 素材目录数据源

**Files:**
- Create: `app/src/main/kotlin/com/liverec/desktop/ui/editing/ClipMaterialCatalog.kt`
- Test: `app/src/test/kotlin/com/liverec/desktop/ui/editing/ClipMaterialCatalogTest.kt`

**Interfaces:**
- Consumes: `RecordingStorage.sessions(root)`、`RecordingStorage.coverJpgIn(dir)`、`RecordingStorage.bestVideoIn(dir)`、`RecordingStorage.relativePathOf(root, dir)`、`RecordingStorage.resolveRelative(root, ref)`、`mediaDirOf(projectDir)`、`ClipSource.session(ref)` / `ClipSource.file(ref)`
- Produces:
  - `enum class MaterialTab(val label: String) { RECORDING("录制视频"), EXTERNAL("外部视频"), IMAGE("图片") }`
  - `data class MaterialItem(val id: String, val tab: MaterialTab, val source: ClipSource, val title: String, val subtitle: String, val file: File, val coverFile: File?)`
  - `fun catalogTabOf(fileName: String): MaterialTab?`
  - `fun loadProjectMedia(projectDir: File): List<MaterialItem>`
  - `fun loadRecordingMaterials(recordingsRoot: File, projectDir: File): List<MaterialItem>`
  - `fun materialIdOf(source: ClipSource): String`
  - `fun addedMaterialIds(segments: List<ClipSegment>): Set<String>`

- [ ] **Step 1: 写失败测试**

```kotlin
package com.liverec.desktop.ui.editing

import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipMaterialCatalogTest {
    @Test
    fun `视频扩展名归入外部视频`() {
        assertEquals(MaterialTab.EXTERNAL, catalogTabOf("a.mp4"))
        assertEquals(MaterialTab.EXTERNAL, catalogTabOf("a.MKV"))
        assertEquals(MaterialTab.EXTERNAL, catalogTabOf("a.webm"))
    }

    @Test
    fun `图片扩展名归入图片`() {
        assertEquals(MaterialTab.IMAGE, catalogTabOf("a.jpg"))
        assertEquals(MaterialTab.IMAGE, catalogTabOf("a.PNG"))
        assertEquals(MaterialTab.IMAGE, catalogTabOf("a.webp"))
    }

    @Test
    fun `未知扩展名返回 null`() {
        assertNull(catalogTabOf("a.txt"))
        assertNull(catalogTabOf("noext"))
    }

    @Test
    fun `项目 media 目录列出已导入文件`() {
        val dir = Files.createTempDirectory("media").toFile()
        val media = File(dir, "media").apply { mkdirs() }
        File(media, "20261024_120000_a.mp4").writeText("x")
        File(media, "20261024_120000_b.jpg").writeText("x")
        File(media, "note.txt").writeText("x")

        val items = loadProjectMedia(dir)

        assertEquals(2, items.size)
        assertTrue(items.all { it.source.kind.name == "FILE" })
        assertTrue(items.first { it.tab == MaterialTab.IMAGE }.title.contains("b"))
    }

    @Test
    fun `已添加按来源判定`() {
        val source = ClipSource.session("bilibili_1/20260101_000000")
        val segments = listOf(ClipSegment.Video(source, 0L, 8000L))
        val ids = addedMaterialIds(segments)
        assertEquals(setOf(materialIdOf(source)), ids)
    }

    @Test
    fun `同一场次的两段只算一个已添加`() {
        val source = ClipSource.session("bilibili_1/20260101_000000")
        val segments = listOf(ClipSegment.Video(source, 0L, 4000L), ClipSegment.Video(source, 4000L, 8000L))
        assertEquals(1, addedMaterialIds(segments).size)
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `export JAVA_HOME="E:/AI/toolchain/jdk" && ./gradlew test --tests "com.liverec.desktop.ui.editing.ClipMaterialCatalogTest"`
Expected: 编译失败，符号未定义。

- [ ] **Step 3: 实现**

`catalogTabOf` 按小写扩展名判：`mp4/mov/mkv/webm/avi/flv` → EXTERNAL，`jpg/jpeg/png/webp/bmp/gif` → IMAGE，其余 null。`materialIdOf` 返回 `"${source.kind.key}:${source.ref}"`。`loadProjectMedia` 扫 `mediaDirOf(projectDir)` 的一级文件、跳过 `.copying` 后缀、按 `catalogTabOf` 分类、标题用文件名（去掉时间戳前缀交给 `importedDisplayName` 那类规则，能直接复用就复用）。`loadRecordingMaterials` 把 `RecordingStorage.sessions(recordingsRoot)` 映射成 `MaterialItem(tab = RECORDING, source = session(relativePath), title = summary.title, subtitle = formatRange(summary), coverFile = coverJpgIn(summary.dir), file = bestVideoIn(summary.dir) ?: summary.dir)`；取不到 ref 或视频文件的场次跳过。

- [ ] **Step 4: 运行测试确认通过**

Run: `export JAVA_HOME="E:/AI/toolchain/jdk" && ./gradlew test --tests "com.liverec.desktop.ui.editing.ClipMaterialCatalogTest"`
Expected: PASS（6 条）

- [ ] **Step 5: 提交**

```bash
git add app/src/main/kotlin/com/liverec/desktop/ui/editing/ClipMaterialCatalog.kt app/src/test/kotlin/com/liverec/desktop/ui/editing/ClipMaterialCatalogTest.kt
git commit -m "feat(editing): 素材目录数据源 —— 三个标签统一成一份 MaterialItem，「已添加」靠来源比对不另存状态"
```

---

### Task 6: 时间线静态渲染

**Files:**
- Create: `app/src/main/kotlin/com/liverec/desktop/ui/editing/TimelineView.kt`

**Interfaces:**
- Consumes: `TimelineMetrics`、`EditorColors`、`totalDurationMs`、`clipOffsetOf`
- Produces: `@Composable fun TimelineView(...)` 的**渲染部分**；本任务先只接数据与绘制，手势在 Task 7 加

```kotlin
@Composable
fun TimelineView(
    segments: List<ClipSegment>,
    selectedIndex: Int,
    playheadMs: Long,
    pxPerSecond: Float,
    magnetEnabled: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    onSelect: (Int) -> Unit,
    onSeek: (Long) -> Unit,
    onMove: (Int, Int) -> Unit,
    onResizeStart: () -> Unit,
    onResize: (Int, TrimEdge, Long) -> Unit,
    onZoomChange: (Float) -> Unit,
    onFit: () -> Unit,
    onToggleMagnet: () -> Unit,
    onSplit: () -> Unit,
    onDelete: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onTrackBounds: (Rect) -> Unit,   // 轨道内容区的窗口根坐标范围，供素材拖放换算落点
    modifier: Modifier = Modifier,
)
```

- [ ] **Step 1: 实现骨架**

结构自上而下：工具条（高 36dp：↶ ↷ ✂ 删除 | 磁吸/适配/缩放滑块的占位）→ 标尺（高 22dp，按 `rulerStepSeconds` 循环画刻度与 `formatRulerLabel`）→ 轨道区（轨道头 96dp「主轨 / n 段」+ 主轨内容横向滚动）。整块背景 `EditorColors.Track`，圆角 12dp，上下留 8dp。

主轨内容宽度取 `max(TimelineMetrics.xForTime(total, pxPerSecond) + 240dp 余量, 视口宽)`，用 `horizontalScroll` 包住。每个片段用 `Box(Modifier.width(w.dp).height(56.dp))` 布局，`w = xForTime(duration, pxPerSecond)` 且 `coerceAtLeast(1.5f)`（1px 块点不中，但等比不能被破坏）。块内：顶部信息条（`第 N 段 · mm:ss`，宽度不足 60dp 时只画胶片条），下面用封面图 + `ContentScale.Crop` 平铺。选中块描边 `EditorColors.ClipStroke` 2dp。

播放头：在轨道内容层叠一个 2dp 宽、贯穿标尺与轨道的 `EditorColors.Playhead` 竖线 + 顶部手柄，位置 `xForTime(playheadMs)`。

- [ ] **Step 2: 编译**

Run: `export JAVA_HOME="E:/AI/toolchain/jdk" && ./gradlew compileKotlin`
Expected: BUILD SUCCESSFUL

- [ ] **Step 3: 提交**

```bash
git add app/src/main/kotlin/com/liverec/desktop/ui/editing/TimelineView.kt
git commit -m "feat(editing): 时间线静态层 —— 标尺、等比片段块、播放头与工具条，手势另起一笔"
```

---

### Task 7: 时间线手势

**Files:**
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/editing/TimelineView.kt`

**Interfaces:**
- Consumes: Task 6 的全部参数、`TimelineMetrics.snapTime`、Task 2 的 `TrimEdge`
- Produces: 无新增类型；补齐参数语义（本任务把 `onSelect/onSeek/onMove/onResize` 接到手势）

- [ ] **Step 1: 实现手势优先级**

每个片段块内按顺序判定：**边缘手柄（左右各 8dp）> 块拖动 > 点击**。

- 块内 `pointerInput(segment.id, pxPerSecond)` 用 `detectTapGestures` 处理单击：`onSelect(index)` 并 `onSeek(clipOffsetOf(segments, index))`。
- 边缘手柄各自一个小 `Box`，`Modifier.width(8.dp).fillMaxHeight().pointerInput(...) { detectHorizontalDragGestures(...) }`：`onDragStart` 调 `onResizeStart()`（由调用方压一次撤销快照），`onHorizontalDrag` 把累计像素换算成毫秒（`deltaPx / pxPerSecond * 1000`）后调 `onResize(index, edge, deltaMs)`。
- 块主体 `pointerInput` 用 `detectHorizontalDragGestures`：累计位移超过 4dp 才算拖动，拖动中在轨道上画一条插入指示线（位置由当前指针 x 换算），松手时把落点换算成目标下标调 `onMove(from, to)`；未超过 4dp 的按下—抬起交给上面的 tap 处理。
- 标尺层 `pointerInput`：`detectTapGestures` → `onSeek(timeForX(x))`；`detectHorizontalDragGestures` → 拖动 likewise 连续 `onSeek`（剪映里拖标尺就是拖播放头）。
- 整条时间线外套 `Modifier.onPointerEvent(PointerEventType.Scroll)`：`Ctrl` 按下时按滚轮方向调 `onZoomChange(zoom ± 0.05)`，否则横向滚。

**拖动期间的索引安全**：所有回调里用到的 `segments` 必须通过 `rememberUpdatedState(segments)` 读取，不能捕获创建手势时的列表快照（Review Focus 4）。

- [ ] **Step 2: 编译**

Run: `export JAVA_HOME="E:/AI/toolchain/jdk" && ./gradlew compileKotlin`
Expected: BUILD SUCCESSFUL

- [ ] **Step 3: 提交**

```bash
git add app/src/main/kotlin/com/liverec/desktop/ui/editing/TimelineView.kt
git commit -m "feat(editing): 时间线手势 —— 边缘手柄优先于块拖动，点标尺定位播放头，Ctrl 滚轮缩放"
```

---

### Task 8: 封面帧缓存与素材库面板

**Files:**
- Create: `app/src/main/kotlin/com/liverec/desktop/ui/editing/CoverFrames.kt`
- Create: `app/src/main/kotlin/com/liverec/desktop/ui/editing/MaterialLibraryPanel.kt`

**Interfaces:**
- Consumes: `FFmpegEngine.extractCover(input, output, offsetSeconds)`、`ClipMaterialCatalog`、`EditorColors`
- Produces:
  - `class CoverFrameCache(cacheDir: File)`，`suspend fun frameFor(video: File, offsetSeconds: Int): File?`（同参数命中缓存直接返回；落盘到 `cacheDir`）
  - `@Composable fun rememberCoverFrameCache(cacheDir: File): CoverFrameCache`
  - `@Composable fun MaterialLibraryPanel(items: List<MaterialItem>, loading: Boolean, addedIds: Set<String>, onAdd: (MaterialItem) -> Unit, onImport: (MaterialTab) -> Unit, onDrag: (MaterialItem, Offset) -> Unit, onDragEnd: (MaterialItem, Offset) -> Unit, modifier: Modifier = Modifier)`（坐标是窗口根坐标）

- [ ] **Step 1: 实现 `CoverFrames.kt`**

缓存文件名 `"${video.name}-${video.length()}-${offsetSeconds}.jpg"`（对文件名做一次哈希，避免路径非法字符）。生成在 `Dispatchers.IO` 上跑 `FFmpegEngine.extractCover`，失败返回 null 且不缓存失败结果。项目缓存目录用 `File(projectDir, ".cache/covers")`。

- [ ] **Step 2: 实现 `MaterialLibraryPanel.kt`**

顶部三个 `FilterChip` 切 `MaterialTab`；下面 `LazyVerticalGrid(GridCells.Adaptive(minSize = 132.dp))`，每项是 16:9 封面 + 标题 + 副标题；右上角 `onImport` 的「导入文件」按钮只在外部视频/图片两个标签显示。已添加的卡片左上角画「已添加」角标。封面帧缺失时显示占位（`EditorColors.Raised` + 首字）。

单击卡片 = `onAdd(item)`。拖动用 `Modifier.pointerInput` + `detectDragGestures`，拖动中把 `onDrag(item, positionInRoot)`、松手时把 `onDragEnd(item, positionInRoot)` 冒泡出去；**面板自己不做落点判定**，由 `ClipEditorScreen` 拿时间线轨道的 `boundsInRoot()` 换算成毫秒再 `insertAtTime`。拖动中在指针旁画一个半透明小卡片作为拖拽反馈。

- [ ] **Step 3: 编译**

Run: `export JAVA_HOME="E:/AI/toolchain/jdk" && ./gradlew compileKotlin`
Expected: BUILD SUCCESSFUL

- [ ] **Step 4: 提交**

```bash
git add app/src/main/kotlin/com/liverec/desktop/ui/editing/CoverFrames.kt app/src/main/kotlin/com/liverec/desktop/ui/editing/MaterialLibraryPanel.kt
git commit -m "feat(editing): 素材库常驻左栏 —— 三标签网格、已添加角标、封面帧按文件指纹缓存"
```

---

### Task 9: 预览与属性面板

**Files:**
- Create: `app/src/main/kotlin/com/liverec/desktop/ui/editing/PreviewPanel.kt`
- Create: `app/src/main/kotlin/com/liverec/desktop/ui/editing/InspectorPanel.kt`

**Interfaces:**
- Consumes: `EditorColors`、`EditorNumberStyle`、`ClipProject.MIN_STILL_MILLIS` / `MAX_STILL_MILLIS`
- Produces:
  - `@Composable fun PreviewPanel(coverPath: File?, label: String, playheadMs: Long, totalMs: Long, onPlay: () -> Unit, modifier: Modifier = Modifier)`
  - `@Composable fun InspectorPanel(segments: List<ClipSegment>, selectedIndex: Int, materialLabel: String?, onJumpTo: () -> Unit, onDelete: () -> Unit, onStillDurationChange: (Long) -> Unit, modifier: Modifier = Modifier)`

- [ ] **Step 1: 实现 `PreviewPanel`**

16:9 黑底容器（`aspectRatio(16f / 9f)`，`ContentScale.Fit`），有封面帧就显示，没有就显示「无预览」加段号。底部一行：`当前时间码 / ▶ / 总时长`，时间码与总时长用 `EditorNumberStyle`。

- [ ] **Step 2: 实现 `InspectorPanel`**

有选中段时列：段号、类型（视频 / 图片）、时长、成片内起点、素材文件名；两个按钮「跳到此段」「删除这一段」。图片额外给一个 `OutlinedTextField` 输时长（秒，整数），失焦或回车时 `coerceIn(1, 600) * 1000` 调 `onStillDurationChange`。无选中时显示项目统计（段数、总时长、创建时间）。

- [ ] **Step 3: 编译**

Run: `export JAVA_HOME="E:/AI/toolchain/jdk" && ./gradlew compileKotlin`
Expected: BUILD SUCCESSFUL

- [ ] **Step 4: 提交**

```bash
git add app/src/main/kotlin/com/liverec/desktop/ui/editing/PreviewPanel.kt app/src/main/kotlin/com/liverec/desktop/ui/editing/InspectorPanel.kt
git commit -m "feat(editing): 预览与属性面板 —— 封面帧预览、时间码、片段参数与图片时长"
```

---

### Task 10: 组装编辑页

**Files:**
- Modify（整体重写）: `app/src/main/kotlin/com/liverec/desktop/ui/screens/ClipEditorScreen.kt`
- Delete: `app/src/main/kotlin/com/liverec/desktop/ui/components/ClipTimeline.kt`
- Delete: `app/src/main/kotlin/com/liverec/desktop/ui/components/ClipMaterialPickerDialog.kt`

**Interfaces:**
- Consumes: 前九个任务的全部产出；保留现有 `ClipEditorScreen(projectId: String, onBack: () -> Unit, onRequestPlay: (PlaybackRequest) -> Unit)`
- Produces: 无新类型；`MainWindow` 只需改调用位置

- [ ] **Step 1: 保留数据层，换掉表现层**

保留并复用现有：加载 `store.read`、`mutate {}`、500ms 防抖 `LaunchedEffect(dirty, project)`、`DisposableEffect { onDispose { flushIfDirty() } }`、导出 job 收集与横幅、`PlaybackRequest` 构造、`ClipMaterialResolver` 解析成 `MaterialPart` 后开预览。

新增状态：`pxPerSecond`（默认 `DEFAULT_PX_PER_SECOND`）、`magnetEnabled`（默认 true）、`dragItem: MaterialItem?`、`pendingResizeSnapshot: ClipProject?`。

- [ ] **Step 2: 版面**

外层 `EditorTheme { Surface(EditorColors.Background) { Column { TopBar(); Row(Modifier.weight(1f)) { MaterialLibraryPanel(Modifier.weight(40f)); PreviewPanel(Modifier.weight(32f)); InspectorPanel(Modifier.weight(28f)) }; TimelineView(Modifier.fillMaxWidth().weight(44f)) } } }`。

顶栏 56dp：返回箭头（先 `flushIfDirty()` 再 `onBack`）、项目名、`n 段 · mm:ss`、右侧「导出成片」。

- [ ] **Step 3: 接动作**

- `onAdd(item)` → 单击追加到末尾：`tab == IMAGE` 时造 `ClipSegment.Still(item.source, 3000L)`，否则造 `ClipSegment.Video(item.source, 0L, 8000L)`，再 `mutate { it.copy(segments = appendClipSegment(it.segments, seg)) }`。
- 拖放：`onTrackBounds` 记下轨道内容区的根坐标 `Rect`；`onDragEnd(item, pos)` 时若 `pos.x` 落在该 `Rect` 内，`timeMs = TimelineMetrics.timeForX(pos.x - rect.left, pxPerSecond) + 当前横向滚动偏移`，按 Task 10 `onAdd` 同样的规则造段后调 `insertAtTime`，再 `mutate` 并选中 `insertedIndex`；不在范围内就忽略（拖动中只画拖拽反馈）。
- `onResizeStart` → 记录当前 project 快照（**不 push**）；`onResize(i, edge, delta)` → 基于快照的 segments 调 `resizeSegment` 并直接写状态（`dirty = true`）；手势结束时 push 快照一次。这实现「一次拖拽 = 一条撤销记录」。
- `onMove(from, to)` → `reorderSegments` + 常规 `mutate`。
- 分割 → `resolvePlayheadSegment` 返回 null 时提示「播放头不在片段上」，否则 `splitSegment` 后 `mutate`。
- 撤销 / 重做 → `undo.undo(project)` / `undo.redo(project)`，替换 project 并置 dirty。
- 删除 → `deleteSegment` + `mutate`，选中下标夹回有效范围。
- `onFit` → `fitPxPerSecond(total, viewportPx)`；viewport 宽由 `onGloballyPositioned` 记。
- 「播放」→ 现有逻辑：flush 后解析选中段为 `PlaybackRequest`。

- [ ] **Step 4: 删除旧组件并编译**

```bash
git rm app/src/main/kotlin/com/liverec/desktop/ui/components/ClipTimeline.kt \
       app/src/main/kotlin/com/liverec/desktop/ui/components/ClipMaterialPickerDialog.kt
export JAVA_HOME="E:/AI/toolchain/jdk" && ./gradlew compileKotlin
```
Expected: BUILD SUCCESSFUL（若还有引用，说明 Task 11 之前就差这一步，回本项目补齐）

- [ ] **Step 5: 跑全部单测**

Run: `export JAVA_HOME="E:/AI/toolchain/jdk" && ./gradlew test`
Expected: 0 failed，用例数 ≥ 215（192 + 新增）

- [ ] **Step 6: 提交**

```bash
git add -A app/src/main/kotlin/com/liverec/desktop/ui
git commit -m "feat(editing): 剪辑页重做成剪映骨架 —— 素材/预览/属性三栏 + 通栏等比时间线，删掉旧卡片式时间线与选材弹窗"
```

---

### Task 11: 编辑页整窗铺满

**Files:**
- Modify: `app/src/main/kotlin/com/liverec/desktop/ui/MainWindow.kt:94-170`

**Interfaces:**
- Consumes: `ClipEditorScreen`、`editingProjectId`、`selectedNav`
- Produces: 无

- [ ] **Step 1: 在播放页提前 return 之后、Onboarding 之前插入编辑页分支**

```kotlin
if (selectedNav == NavItem.EDITING) {
    val projectId = editingProjectId
    if (projectId != null) {
        ClipEditorScreen(
            projectId = projectId,
            onBack = { editingProjectId = null },
            onRequestPlay = { playback = it },
        )
        return@LiveRecDesktopTheme
    }
}
```

- [ ] **Step 2: 删掉 `Row` 里 `NavItem.EDITING` 的编辑器分支**

只留 `EditingScreen(onOpenEditor = { editingProjectId = it }, onRequestPlay = { playback = it })`。

- [ ] **Step 3: 编译**

Run: `export JAVA_HOME="E:/AI/toolchain/jdk" && ./gradlew compileKotlin`
Expected: BUILD SUCCESSFUL

- [ ] **Step 4: 提交**

```bash
git add app/src/main/kotlin/com/liverec/desktop/ui/MainWindow.kt
git commit -m "feat(editing): 剪辑页整窗铺满 —— 980dp 窗口减去 200dp 侧栏后三栏只剩挤，剪映本身也没有全局侧栏"
```

---

### Task 12: 打包与实机走查

**Files:** 无源码改动（发现问题就回到对应任务修）

**Interfaces:** 无

- [ ] **Step 1: 杀进程后编译打包**

```bash
taskkill //F //IM javaw.exe
export JAVA_HOME="E:/AI/toolchain/jdk" && ./gradlew packageUberJarForCurrentOS --rerun-tasks
```
Expected: `app/build/compose/jars/LiveRecDesktop-windows-x64-1.0.0.jar` 时间戳更新

- [ ] **Step 2: 启动并导航**

`cmd //c start` 起 jar（不要 `nohup ... &`），等窗口出现后发 `NAV EDITING`（IPC 端口 29876）打开草稿「导出验证」。

- [ ] **Step 3: 逐条走查（每条截图 + vision 确认）**

1. 版面：三栏 + 通栏时间线，比例接近 40/32/28 与 44%；
2. 素材库点一张录制 → 时间线末尾出现一段，`project.json` 更新；
3. 拖块换位 → 顺序变化并落盘；
4. 拖块右边缘约 3 秒 → 时长变化并落盘；
5. 点标尺 8 秒处 → 播放头移动、选中段切换；
6. 缩放滑块 → 片段等比伸缩，标尺刻度随之变；
7. 分割 / 删除 / 撤销 / 重做 各自生效；
8. **Review Focus 3**：把一段裁到 0.5 秒，缩到最小，仍能点中并拖右边缘；
9. **Review Focus 5**：窗口拖到最小 980x640，三栏不塌、时间线仍在；
10. 导出仍能产出成片（沿用 16 秒草稿）。

- [ ] **Step 4: 提交走查中修掉的缺陷**

按实际改动分笔提交，信息里写清症状（「不报错、只是静默给错结果」类优先）。

---

## 自检

- **规格覆盖**：§6 版面 → Task 10/11；§7.1 尺度 → Task 3/6/7；§7.2 片段块 → Task 6；§7.2.1 裁剪边界 → Task 2；§7.3 手势 → Task 7；§7.4 撤销/重做 → Task 1/10；§8 素材库 → Task 5/8；§9 预览与属性 → Task 9；§10 主题 → Task 4；§11 验收 → Task 12。§4 非目标无任务（正确）。
- **不在本次范围**：胶片条按时间点抽多帧（v1 用同一张封面平铺）、内嵌播放器、多轨。
- **Review Focus 归属**：1、2 → Task 2 的测试；3 → Task 3 最后一条测试 + Task 12 第 8 项；4 → Task 7 Step 1 的约束 + Task 12 走查；5 → Task 12 第 9 项。
