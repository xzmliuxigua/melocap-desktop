package com.liverec.desktop.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowScope
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.WindowAmbientPhaseHost
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Dimension
import java.awt.Point
import java.awt.Rectangle
import java.awt.Window
import com.sun.jna.platform.win32.WinUser
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.SwingUtilities

class DesktopWindowChromePerfTest {

    @Test
    fun `computeBorderlessFullscreenStyles strips frame and maximize bits while keeping visibility and topmost`() {
        val style = WinUser.WS_OVERLAPPEDWINDOW or
            WinUser.WS_VISIBLE or
            WinUser.WS_CLIPCHILDREN or
            WinUser.WS_CLIPSIBLINGS or
            WinUser.WS_POPUP or
            WinUser.WS_MAXIMIZE or
            WinUser.WS_BORDER or
            WinUser.WS_DLGFRAME
        val exStyle = WindowsNativeWindowOps.WS_EX_DLGMODALFRAME or
            WindowsNativeWindowOps.WS_EX_WINDOWEDGE or
            WindowsNativeWindowOps.WS_EX_CLIENTEDGE or
            WindowsNativeWindowOps.WS_EX_STATICEDGE or
            WindowsNativeWindowOps.WS_EX_TOPMOST

        val (fsStyle, fsExStyle) = WindowsNativeWindowOps.computeBorderlessFullscreenStyles(style, exStyle)
        assertEquals(0, fsStyle and WinUser.WS_CAPTION)
        assertEquals(0, fsStyle and WinUser.WS_THICKFRAME)
        assertEquals(0, fsStyle and WinUser.WS_SYSMENU)
        assertEquals(0, fsStyle and WinUser.WS_MINIMIZEBOX)
        assertEquals(0, fsStyle and WinUser.WS_MAXIMIZEBOX)
        assertEquals(0, fsStyle and WinUser.WS_BORDER)
        assertEquals(0, fsStyle and WinUser.WS_DLGFRAME)
        assertEquals(0, fsStyle and WinUser.WS_MAXIMIZE)
        assertTrue((fsStyle and WinUser.WS_VISIBLE) != 0)
        assertTrue((fsStyle and WinUser.WS_CLIPCHILDREN) != 0)
        assertTrue((fsStyle and WinUser.WS_CLIPSIBLINGS) != 0)
        assertTrue((fsStyle and WinUser.WS_POPUP) != 0)

        assertEquals(0, fsExStyle and WindowsNativeWindowOps.WS_EX_DLGMODALFRAME)
        assertEquals(0, fsExStyle and WindowsNativeWindowOps.WS_EX_WINDOWEDGE)
        assertEquals(0, fsExStyle and WindowsNativeWindowOps.WS_EX_CLIENTEDGE)
        assertEquals(0, fsExStyle and WindowsNativeWindowOps.WS_EX_STATICEDGE)
        assertTrue((fsExStyle and WindowsNativeWindowOps.WS_EX_TOPMOST) != 0)
    }

    @Test
    fun `computeRestoredWindowStyles restores frame clears stale max-min and preserves live topmost toggle`() {
        val savedStyle = WinUser.WS_OVERLAPPEDWINDOW or WinUser.WS_MAXIMIZE or WinUser.WS_MINIMIZE or WinUser.WS_VISIBLE
        val savedExWithoutTopMost = WindowsNativeWindowOps.WS_EX_WINDOWEDGE
        val savedExWithTopMost = WindowsNativeWindowOps.WS_EX_WINDOWEDGE or WindowsNativeWindowOps.WS_EX_TOPMOST

        // 全屏期间用户开启置顶：退出后应保留 WS_EX_TOPMOST，同时清除陈旧的最大化/最小化位
        val (restoredStyleOn, restoredExOn) = WindowsNativeWindowOps.computeRestoredWindowStyles(
            savedStyle = savedStyle,
            savedExStyle = savedExWithoutTopMost,
            currentStyle = WinUser.WS_VISIBLE,
            currentExStyle = WindowsNativeWindowOps.WS_EX_TOPMOST,
        )
        assertTrue((restoredStyleOn and WinUser.WS_CAPTION) != 0)
        assertTrue((restoredStyleOn and WinUser.WS_THICKFRAME) != 0)
        assertTrue((restoredStyleOn and WinUser.WS_VISIBLE) != 0)
        assertEquals(0, restoredStyleOn and WinUser.WS_MAXIMIZE)
        assertEquals(0, restoredStyleOn and WinUser.WS_MINIMIZE)
        assertTrue((restoredExOn and WindowsNativeWindowOps.WS_EX_WINDOWEDGE) != 0)
        assertTrue((restoredExOn and WindowsNativeWindowOps.WS_EX_TOPMOST) != 0)

        // 全屏期间用户关闭置顶：退出后不得把旧 WS_EX_TOPMOST 强行写回
        val (_, restoredExOff) = WindowsNativeWindowOps.computeRestoredWindowStyles(
            savedStyle = savedStyle,
            savedExStyle = savedExWithTopMost,
            currentStyle = 0,
            currentExStyle = 0,
        )
        assertTrue((restoredExOff and WindowsNativeWindowOps.WS_EX_WINDOWEDGE) != 0)
        assertEquals(0, restoredExOff and WindowsNativeWindowOps.WS_EX_TOPMOST)

        // Win32 Z 序句柄：置顶用 HWND_TOPMOST(-1)，取消置顶必须用 HWND_NOTOPMOST(-2)
        assertEquals(
            WindowsNativeWindowOps.HWND_TOPMOST,
            WindowsNativeWindowOps.resolveFullscreenInsertAfter(isTopMost = true),
        )
        assertEquals(
            WindowsNativeWindowOps.HWND_NOTOPMOST,
            WindowsNativeWindowOps.resolveFullscreenInsertAfter(isTopMost = false),
        )
    }

    @Test
    fun `borderless fullscreen safely no-ops on undisplayable window`() {
        val window = Window(null)
        try {
            assertEquals(null, WindowsNativeWindowOps.enterBorderlessFullscreen(window))
            val dummySnapshot = WindowsNativeWindowOps.BorderlessFullscreenSnapshot(
                style = WinUser.WS_OVERLAPPEDWINDOW,
                exStyle = 0,
                wasMaximized = false,
                placementFlags = 0,
                placementShowCmd = WinUser.SW_SHOWNORMAL,
                minPosition = Point(0, 0),
                maxPosition = Point(0, 0),
                normalRect = Rectangle(0, 0, 1200, 740),
                fallbackWindowRect = Rectangle(0, 0, 1200, 740),
                hadPlacement = false,
            )
            assertFalse(WindowsNativeWindowOps.exitBorderlessFullscreen(window, dummySnapshot))
        } finally {
            window.dispose()
        }
    }

    @Test
    fun `packScreenPoint preserves positive and negative multi-monitor coordinates`() {
        val pos = WindowsNativeWindowOps.packScreenPoint(1920, 48)
        assertEquals(1920, (pos and 0xFFFFL).toShort().toInt())
        assertEquals(48, ((pos ushr 16) and 0xFFFFL).toShort().toInt())

        val neg = WindowsNativeWindowOps.packScreenPoint(-500, -120)
        assertEquals(-500, (neg and 0xFFFFL).toShort().toInt())
        assertEquals(-120, ((neg ushr 16) and 0xFFFFL).toShort().toInt())
    }

    @Test
    fun `computePhysicalMinSize and computeResizedBounds enforce 980x640 across DPIs with zero anchor drift`() {
        assertEquals(Dimension(980, 640), WindowsNativeWindowOps.computePhysicalMinSize(980, 640, 1.0, 1.0))
        assertEquals(Dimension(1225, 800), WindowsNativeWindowOps.computePhysicalMinSize(980, 640, 1.25, 1.25))
        assertEquals(Dimension(1470, 960), WindowsNativeWindowOps.computePhysicalMinSize(980, 640, 1.5, 1.5))

        // 150% DPI 物理坐标系下向左/向右拖左边，右侧锚点必须 0px 漂移且严格不小于 1470px
        val startRect = Rectangle(270, 210, 1620, 1080)
        val anchorRight = startRect.x + startRect.width
        val anchorBottom = startRect.y + startRect.height
        val startCursor = Point(272, 400)
        for (dx in listOf(-45, -1, 1, 2, 3, 5, 100, 500)) {
            val resized = WindowsNativeWindowOps.computeResizedBounds(
                startRect = startRect,
                startCursor = startCursor,
                currentCursor = Point(startCursor.x + dx, startCursor.y),
                edgeMask = WindowsNativeWindowOps.EDGE_LEFT,
                minW = 1470,
                minH = 960,
            )
            assertEquals("Left-edge resize must keep physical right edge anchored (dx=$dx)", anchorRight, resized.x + resized.width)
            assertTrue("Left-edge resize must never shrink below 150% min width (dx=$dx)", resized.width >= 1470)
        }

        // 拖动左上角时右侧与底侧锚点均必须 0px 漂移
        val nwClamped = WindowsNativeWindowOps.computeResizedBounds(
            startRect = startRect,
            startCursor = Point(272, 212),
            currentCursor = Point(900, 900),
            edgeMask = WindowsNativeWindowOps.EDGE_TOP or WindowsNativeWindowOps.EDGE_LEFT,
            minW = 1470,
            minH = 960,
        )
        assertEquals(1470, nwClamped.width)
        assertEquals(960, nwClamped.height)
        assertEquals(anchorRight, nwClamped.x + nwClamped.width)
        assertEquals(anchorBottom, nwClamped.y + nwClamped.height)
    }

    @Test
    fun `computeRestoredBoundsForDrag positions window proportionally under cursor and clamps to work area`() {
        val workArea = Rectangle(0, 0, 1707, 1020)
        val maxBounds = Rectangle(0, 0, 1707, 1020)
        val floatingSize = Dimension(1160, 720)

        // 中央区域拖离最大化
        val centerRestored = WindowsNativeWindowOps.computeRestoredBoundsForDrag(
            maxBounds = maxBounds,
            screenWorkArea = workArea,
            pressScreen = Point(853, 24),
            currentScreen = Point(870, 42),
            floatingSize = floatingSize,
        )
        assertEquals(1160, centerRestored.width)
        assertEquals(720, centerRestored.height)
        assertTrue(
            "Cursor X must remain inside restored titlebar (bounds=$centerRestored)",
            870 in centerRestored.x..(centerRestored.x + centerRestored.width),
        )
        assertEquals(18, centerRestored.y)

        // 靠右边缘拖离最大化应被钳制在工作区内且标题栏仍覆盖光标
        val rightEdgeRestored = WindowsNativeWindowOps.computeRestoredBoundsForDrag(
            maxBounds = maxBounds,
            screenWorkArea = workArea,
            pressScreen = Point(1650, 20),
            currentScreen = Point(1660, 32),
            floatingSize = floatingSize,
        )
        assertTrue(rightEdgeRestored.x + rightEdgeRestored.width <= workArea.x + workArea.width)
        assertTrue(1660 in rightEdgeRestored.x..(rightEdgeRestored.x + rightEdgeRestored.width))

        // 左侧负坐标副屏应保持在副屏工作区内
        val leftMonitor = Rectangle(-1920, 0, 1920, 1040)
        val multiMonRestored = WindowsNativeWindowOps.computeRestoredBoundsForDrag(
            maxBounds = leftMonitor,
            screenWorkArea = leftMonitor,
            pressScreen = Point(-960, 22),
            currentScreen = Point(-940, 36),
            floatingSize = floatingSize,
        )
        assertTrue(multiMonRestored.x >= leftMonitor.x)
        assertTrue(multiMonRestored.x + multiMonRestored.width <= leftMonitor.x + leftMonitor.width)
    }

    @Test
    fun `WindowResizeFreezeHost holds resize freeze without flapping while border is held and auto-settles native drag`() {
        var targetWidth by mutableStateOf(420.dp)
        var observedResizing = false
        var observedDragging = false
        var controller: WindowInteractionController? = null
        val mockButtonDown = AtomicBoolean(false)
        val mockInMoveSize = AtomicBoolean(false)

        lateinit var scene: TypographyScene
        SwingUtilities.invokeAndWait {
            scene = TypographyScene(IntSize(900, 400), 1f) {
                WindowResizeFreezeHostImpl(
                    modifier = Modifier.size(targetWidth, 240.dp),
                    settleDelayMs = 60L,
                    window = null,
                    primaryButtonDownProvider = { mockButtonDown.get() },
                    nativeMoveSizeProvider = { mockInMoveSize.get() },
                ) {
                    val resizing = LocalIsWindowResizing.current
                    val dragging = LocalIsWindowDragging.current
                    val ctrl = LocalWindowInteractionController.current
                    SideEffect {
                        observedResizing = resizing
                        observedDragging = dragging
                        controller = ctrl
                    }
                }
            }
            scene.render()
        }

        try {
            assertNotNull(controller)
            assertFalse("Initial resizing must be false", observedResizing)
            assertFalse("Initial dragging must be false", observedDragging)

            // 1) beginResize() 在任何尺寸变化前即冻结，且按住停顿超过 settleDelayMs*2 绝不闪烁回落
            SwingUtilities.invokeAndWait {
                controller!!.beginResize()
                scene.render()
            }
            assertTrue("beginResize must freeze immediately before frame #1 size change", observedResizing)

            SwingUtilities.invokeAndWait {
                targetWidth = 560.dp
                scene.render()
            }
            Thread.sleep(160L)
            SwingUtilities.invokeAndWait { scene.render() }
            assertTrue("Holding border past settleDelayMs must NOT flap LocalIsWindowResizing to false", observedResizing)

            // 松手后立即恢复（最后一次尺寸变化已超过 settleDelayMs）
            SwingUtilities.invokeAndWait {
                controller!!.endResize()
                scene.render()
            }
            assertFalse("endResize after pause must settle back to false", observedResizing)

            // 2) 原生拖拽期间：按键按下或处于系统移动循环内时保持 LocalIsWindowDragging=true，松手并静止后自动回落
            mockButtonDown.set(true)
            mockInMoveSize.set(true)
            SwingUtilities.invokeAndWait {
                controller!!.beginNativeDrag()
                scene.render()
            }
            assertTrue("beginNativeDrag must activate LocalIsWindowDragging immediately", observedDragging)

            Thread.sleep(150L)
            SwingUtilities.invokeAndWait { scene.render() }
            assertTrue("Native drag must stay active while primary button is down", observedDragging)

            mockButtonDown.set(false)
            mockInMoveSize.set(false)
            val deadline = System.nanoTime() + 1_500_000_000L
            while (observedDragging && System.nanoTime() < deadline) {
                Thread.sleep(25L)
                SwingUtilities.invokeAndWait { scene.render() }
            }
            assertFalse("Native drag must auto-settle to false once button is up and movement stops", observedDragging)
        } finally {
            SwingUtilities.invokeAndWait { scene.close() }
        }
    }

    @Test
    fun `EdgeResizeStrip freezes immediately on press coalesces cursor reads and enforces 980x640 min size`() {
        val awtWindow = Window(null).apply {
            minimumSize = Dimension(980, 640)
            setBounds(200, 120, 1100, 720)
        }
        val mockCursor = Point(202, 300)
        val cursorReadCount = AtomicInteger(0)
        var observedResizing = false

        try {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1100, 720), 1f) {
                    LiveRecDesktopTheme(isDark = true) {
                        WindowResizeFreezeHost(
                            modifier = Modifier.fillMaxSize(),
                            settleDelayMs = 60L,
                        ) {
                            val resizing = LocalIsWindowResizing.current
                            SideEffect { observedResizing = resizing }
                            Box(Modifier.fillMaxSize()) {
                                WindowEdgeResizeHandlesImpl(
                                    window = awtWindow,
                                    enabled = true,
                                    pointerScreenProvider = {
                                        cursorReadCount.incrementAndGet()
                                        Point(mockCursor)
                                    },
                                )
                            }
                        }
                    }
                }.use { scene ->
                    scene.render()
                    assertFalse(observedResizing)

                    // 1) 按下左边框瞬间（尚未移动）即进入冻结态
                    scene.pointerDown(Offset(3f, 300f))
                    assertTrue("Pressing edge handle must activate LocalIsWindowResizing before first setBounds", observedResizing)

                    val readsAfterPress = cursorReadCount.get()
                    // 2) 向右拖动超过最小宽度 980，右侧锚点 (200+1100=1300) 应严丝合缝保持不动
                    mockCursor.setLocation(450, 300)
                    scene.pointerMove(Offset(250f, 300f), primaryPressed = true)
                    assertEquals("Min width 980 must be enforced", 980, awtWindow.width)
                    assertEquals("Anchored right edge must remain invariant", 1300, awtWindow.x + awtWindow.width)
                    assertTrue(
                        "Coalesced frame flush must only sample cursor once per move render",
                        cursorReadCount.get() - readsAfterPress <= 2,
                    )
                    assertTrue("Still holding border must keep LocalIsWindowResizing true", observedResizing)

                    // 3) 释放指针后回落至 false
                    scene.pointerUp(Offset(250f, 300f))
                    val deadline = System.nanoTime() + 1_500_000_000L
                    while (observedResizing && System.nanoTime() < deadline) {
                        Thread.sleep(20L)
                        scene.render()
                    }
                    assertFalse("Releasing edge handle must settle LocalIsWindowResizing back to false", observedResizing)
                }
            }
        } finally {
            awtWindow.dispose()
        }
    }

    @Test
    fun `WindowDragHandleArea restores maximized window proportionally and native handoff exits cleanly without false double click`() {
        val awtWindow = Window(null).apply {
            minimumSize = Dimension(980, 640)
            setBounds(0, 0, 1707, 1020)
        }
        val dragScope = object : WindowScope {
            override val window: Window = awtWindow
        }
        val mockCursor = Point(850, 24)
        var isMaximized by mutableStateOf(true)
        var restoredBounds: Rectangle? = null
        var doubleClicks = 0
        var childClicks = 0
        val nativeHandoffCount = AtomicInteger(0)
        var observedDragging = false
        val mockButtonDown = AtomicBoolean(false)
        val mockInMoveSize = AtomicBoolean(false)

        try {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(600, 80), 1f) {
                    LiveRecDesktopTheme(isDark = true) {
                        val chromeActions = WindowChromeActions(
                            isMaximized = isMaximized,
                            onMinimize = {},
                            onToggleMaximize = { isMaximized = !isMaximized },
                            onClose = {},
                            onRestoreToBounds = { bounds ->
                                restoredBounds = Rectangle(bounds)
                                isMaximized = false
                                awtWindow.setBounds(bounds)
                            },
                        )
                        CompositionLocalProvider(
                            LocalWindowDragScope provides dragScope,
                            LocalWindowChromeActions provides chromeActions,
                        ) {
                            WindowResizeFreezeHostImpl(
                                modifier = Modifier.fillMaxSize(),
                                settleDelayMs = 50L,
                                window = awtWindow,
                                primaryButtonDownProvider = { mockButtonDown.get() },
                                nativeMoveSizeProvider = { mockInMoveSize.get() },
                            ) {
                                val dragging = LocalIsWindowDragging.current
                                SideEffect { observedDragging = dragging }
                                WindowDragHandleAreaImpl(
                                    onDoubleClick = { doubleClicks++ },
                                    pointerScreenProvider = { Point(mockCursor) },
                                    nativeDragStarter = {
                                        nativeHandoffCount.incrementAndGet()
                                        true
                                    },
                                    nativeDragEligible = { _, _ -> true },
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    Row(Modifier.fillMaxSize().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            modifier = Modifier
                                                .testTag("native-handoff-child-btn")
                                                .size(80.dp, 36.dp)
                                                .clickable { childClicks++ },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }.use { scene ->
                    scene.render()
                    assertFalse(
                        "Default eligibility check must disable native drag when custom pointerScreenProvider is injected",
                        shouldUseWindowsNativeDrag(awtWindow) { Point(mockCursor) },
                    )

                    // 1) 从最大化状态拖动超过阈值：先按比例还原，再交接原生拖拽并干净退出按压态（模拟 Windows 吃掉 WM_LBUTTONUP）
                    mockButtonDown.set(true)
                    mockInMoveSize.set(true)
                    scene.pointerDown(Offset(300f, 24f))
                    mockCursor.setLocation(872, 42)
                    scene.pointerMove(Offset(322f, 42f), primaryPressed = true)

                    assertFalse("Dragging from maximized must restore window to floating", isMaximized)
                    assertNotNull("onRestoreToBounds must be invoked with proportional bounds", restoredBounds)
                    assertEquals("Native drag handoff must be invoked exactly once", 1, nativeHandoffCount.get())
                    assertTrue("LocalIsWindowDragging must become true on native drag handoff", observedDragging)
                    assertEquals("Native drag must never trigger double click", 0, doubleClicks)

                    // 模拟 Windows 原生拖拽结束（不发 pointerUp，直接按键抬起 + 退出移动循环）
                    mockButtonDown.set(false)
                    mockInMoveSize.set(false)
                    val deadline = System.nanoTime() + 1_500_000_000L
                    while (observedDragging && System.nanoTime() < deadline) {
                        Thread.sleep(20L)
                        scene.render()
                    }
                    assertFalse("Native drag must settle back to false after mouse release", observedDragging)

                    // 2) 原生拖拽结束后单击空白区不得误触双击，且子按钮仍可正常点击
                    scene.pointerDown(Offset(300f, 24f))
                    scene.pointerUp(Offset(300f, 24f))
                    assertEquals("Single click after native drag must NOT trigger double click", 0, doubleClicks)

                    scene.pointerDown(Offset(40f, 26f))
                    scene.pointerUp(Offset(40f, 26f))
                    assertEquals("Child button must remain clickable immediately after native drag", 1, childClicks)
                }
            }
        } finally {
            awtWindow.dispose()
        }
    }

    @Test
    fun `WindowAmbientPhaseHost keeps single State identity with zero subtree recompositions and freezes phase in place`() {
        val subtreeRecompositions = AtomicInteger(0)
        var currentPhaseState: State<Float>? = null
        var controller: WindowInteractionController? = null

        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(200, 100), 1f) {
                WindowResizeFreezeHostImpl(
                    modifier = Modifier.fillMaxSize(),
                    settleDelayMs = 60L,
                    window = null,
                    primaryButtonDownProvider = { false },
                    nativeMoveSizeProvider = { false },
                ) {
                    WindowAmbientPhaseHost(systemAnimationAllowed = true) {
                        subtreeRecompositions.incrementAndGet()
                        currentPhaseState = LocalCardAmbientPhase.current
                        controller = LocalWindowInteractionController.current
                    }
                }
            }.use { scene ->
                scene.render()
                assertEquals("Initial composition must run exactly once", 1, subtreeRecompositions.get())
                assertNotNull("LocalCardAmbientPhase must be provided", currentPhaseState)
                assertNotNull("LocalWindowInteractionController must be provided", controller)
                val firstInstance = currentPhaseState!!
                val phaseRunning = firstInstance.value
                assertTrue("Ambient phase must advance smoothly when idle (phase=$phaseRunning)", phaseRunning > 0f)

                // 切换 resizing=true：零子树重组、同一个 State 实例、相位原地冻结不回零
                controller!!.beginResize()
                scene.render()
                assertEquals("Toggling LocalIsWindowResizing must cause ZERO subtree recompositions", 1, subtreeRecompositions.get())
                assertSame("LocalCardAmbientPhase State identity must never swap", firstInstance, currentPhaseState)
                val frozenDuringResize = firstInstance.value
                assertTrue("Paused ambient phase must freeze in place rather than snapping to 0f", frozenDuringResize >= phaseRunning)
                scene.render()
                assertEquals("Phase must stay strictly frozen across frames while resizing", frozenDuringResize, firstInstance.value, 0.00001f)

                // 恢复 resizing=false：继续零子树重组，并从冻结值平滑续播
                controller!!.endResize()
                scene.render()
                assertEquals("Ending resize must cause ZERO subtree recompositions", 1, subtreeRecompositions.get())
                val resumedPhase = firstInstance.value
                assertTrue("Phase must resume forward from frozen value ($resumedPhase > $frozenDuringResize)", resumedPhase > frozenDuringResize)

                // 切换 dragging=true -> false：同样零子树重组且原地冻结
                controller!!.beginDrag()
                scene.render()
                assertEquals("Toggling LocalIsWindowDragging must cause ZERO subtree recompositions", 1, subtreeRecompositions.get())
                val frozenDuringDrag = firstInstance.value
                scene.render()
                assertEquals("Phase must stay strictly frozen while dragging", frozenDuringDrag, firstInstance.value, 0.00001f)

                controller!!.endDrag()
                scene.render()
                assertEquals("Ending drag must cause ZERO subtree recompositions", 1, subtreeRecompositions.get())
                assertTrue("Phase must resume after drag settles", firstInstance.value > frozenDuringDrag)
            }
        }
    }
}
