package com.liverec.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowScope
import com.liverec.desktop.data.MultiViewLayout
import com.liverec.desktop.multiview.MultiViewController
import com.liverec.desktop.ui.components.LocalWindowChromeActions
import com.liverec.desktop.ui.components.LocalWindowDragScope
import com.liverec.desktop.ui.components.WindowChromeActions
import com.liverec.desktop.ui.screens.MultiViewScreen
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.awt.Window
import java.io.File
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.math.abs

class MultiViewLayoutUiTest {

    @Before
    fun setUp() {
        MultiViewController.resetForTest()
    }

    @After
    fun tearDown() {
        MultiViewController.resetForTest()
    }

    private fun TypographyScene.tileBounds(slotIndex: Int): Rect {
        val tag = "multiview-tile-$slotIndex"
        val node = semanticsNodes().firstOrNull {
            it.config.getOrNull(SemanticsProperties.TestTag) == tag
        }
        assertNotNull("Expected tile with testTag '$tag'", node)
        val outerBounds = node!!.boundsInRoot
        val innerClickable = node.children.firstOrNull {
            it.config.getOrNull(SemanticsActions.OnClick) != null
        }
        assertNotNull("Expected clickable inner tile surface inside ContextMenuArea for '$tag'", innerClickable)
        val innerBounds = innerClickable!!.boundsInRoot
        assertApprox("$tag inner width matches outer", outerBounds.width, innerBounds.width, 1f)
        assertApprox("$tag inner height matches outer", outerBounds.height, innerBounds.height, 1f)
        return outerBounds
    }

    private fun TypographyScene.nodeByDescription(desc: String): SemanticsNode? =
        semanticsNodes().firstOrNull {
            it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { s -> s.contains(desc) }
        }

    private fun TypographyScene.nodeByText(text: String): SemanticsNode? =
        semanticsNodes().firstOrNull {
            it.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { s -> s.text } == text
        }

    private fun assertApprox(label: String, expected: Float, actual: Float, tolerancePx: Float = 2.5f) {
        assertTrue(
            "$label expected ~$expected (±$tolerancePx), got $actual",
            abs(expected - actual) <= tolerancePx,
        )
    }

    @Test
    fun `all 6 multi-view layouts and focused mode fill full canvas with exact proportions`() {
        val sceneW = 1000
        val sceneH = 700
        val chrome = WindowChromeActions(
            isMaximized = false,
            onMinimize = {},
            onToggleMaximize = {},
            onClose = {},
        )

        fun runLayout(layout: MultiViewLayout, focusedSlot: Int? = null, verify: (Map<Int, Rect>) -> Unit) {
            MultiViewController.resetForTest()
            MultiViewController.setLayout(layout)
            if (focusedSlot != null) {
                MultiViewController.assignSlot(focusedSlot, "dummy-streamer")
                MultiViewController.toggleFocusSlot(focusedSlot)
            }
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(sceneW, sceneH), 1f) {
                    LiveRecDesktopTheme(isDark = true) {
                        CompositionLocalProvider(LocalWindowChromeActions provides chrome) {
                            MultiViewScreen(isPopoutWindow = false, hostVisible = false)
                        }
                    }
                }.use { scene ->
                    scene.render()
                    val bounds = if (focusedSlot != null) {
                        mapOf(focusedSlot to scene.tileBounds(focusedSlot))
                    } else {
                        (0 until layout.slotCount).associateWith { scene.tileBounds(it) }
                    }
                    verify(bounds)
                }
            }
        }

        // 顶部 56dp 栏 + 0.7dp 分割线 + 6dp 内边距 → 画布高度约 700 - 57 - 12 = 631px，宽度 1000 - 12 = 988px
        val expectedCanvasW = sceneW - 12f
        val expectedCanvasH = sceneH - 56.7f - 12f
        val gap = 5f

        // 1) SINGLE: 单格铺满 100% 画布
        runLayout(MultiViewLayout.SINGLE) { b ->
            val t0 = b[0]!!
            assertApprox("SINGLE width", expectedCanvasW, t0.width)
            assertApprox("SINGLE height", expectedCanvasH, t0.height)
        }

        // 2) DUAL: 1x2 左右 1:1 铺满全高
        runLayout(MultiViewLayout.DUAL) { b ->
            val t0 = b[0]!!
            val t1 = b[1]!!
            assertApprox("DUAL equal widths", t0.width, t1.width)
            assertApprox("DUAL total width", expectedCanvasW, t0.width + gap + t1.width)
            assertApprox("DUAL t0 height", expectedCanvasH, t0.height)
            assertApprox("DUAL t1 height", expectedCanvasH, t1.height)
            assertApprox("DUAL bottom align", t0.bottom, t1.bottom)
        }

        // 3) ONE_PLUS_TWO: 左 2/3 主屏全高 + 右 1/3 上下均分全高（杜绝塌缩与右下黑洞）
        runLayout(MultiViewLayout.ONE_PLUS_TWO) { b ->
            val t0 = b[0]!!
            val t1 = b[1]!!
            val t2 = b[2]!!
            assertApprox("1+2 hero width = 2x side", t1.width * 2f, t0.width, 3f)
            assertApprox("1+2 total width", expectedCanvasW, t0.width + gap + t1.width)
            assertApprox("1+2 hero full height", expectedCanvasH, t0.height)
            assertApprox("1+2 right equal heights", t1.height, t2.height)
            assertApprox("1+2 right fills full height", expectedCanvasH, t1.height + gap + t2.height)
            assertApprox("1+2 right bottom matches hero bottom", t0.bottom, t2.bottom)
            assertApprox("1+2 right column aligned", t1.left, t2.left)
        }

        // 4) GRID_2X2: 2x2 等分四象限铺满画布
        runLayout(MultiViewLayout.GRID_2X2) { b ->
            val expectedCellW = (expectedCanvasW - gap) / 2f
            val expectedCellH = (expectedCanvasH - gap) / 2f
            for (i in 0..3) {
                val t = b[i]!!
                assertApprox("2x2[$i] width", expectedCellW, t.width)
                assertApprox("2x2[$i] height", expectedCellH, t.height)
            }
            assertApprox("2x2 top/bottom span", expectedCanvasH, b[2]!!.bottom - b[0]!!.top)
            assertApprox("2x2 left/right span", expectedCanvasW, b[1]!!.right - b[0]!!.left)
        }

        // 5) ONE_PLUS_FIVE: 上 2/3（左 2:1 右上下两格） + 下 1/3 三等分
        runLayout(MultiViewLayout.ONE_PLUS_FIVE) { b ->
            val t0 = b[0]!!
            val t1 = b[1]!!
            val t2 = b[2]!!
            val t3 = b[3]!!
            val t4 = b[4]!!
            val t5 = b[5]!!
            assertApprox("1+5 hero width = 2x side", t1.width * 2f, t0.width, 3f)
            assertApprox("1+5 top height = 2x bottom height", t3.height * 2f, t0.height, 3f)
            assertApprox("1+5 right stack matches hero height", t0.height, t1.height + gap + t2.height)
            assertApprox("1+5 bottom 3 equal width", t3.width, t4.width)
            assertApprox("1+5 bottom 3 equal width 2", t4.width, t5.width)
            assertApprox("1+5 total width", expectedCanvasW, t3.width + t4.width + t5.width + gap * 2f)
            assertApprox("1+5 total height", expectedCanvasH, t0.height + gap + t3.height)
        }

        // 6) GRID_3X3: 3x3 九宫格等分铺满画布
        runLayout(MultiViewLayout.GRID_3X3) { b ->
            val expectedCellW = (expectedCanvasW - gap * 2f) / 3f
            val expectedCellH = (expectedCanvasH - gap * 2f) / 3f
            for (i in 0..8) {
                val t = b[i]!!
                assertApprox("3x3[$i] width", expectedCellW, t.width)
                assertApprox("3x3[$i] height", expectedCellH, t.height)
            }
            assertApprox("3x3 total span W", expectedCanvasW, b[8]!!.right - b[0]!!.left)
            assertApprox("3x3 total span H", expectedCanvasH, b[8]!!.bottom - b[0]!!.top)
        }

        // 7) 聚焦单格放大模式：铺满 100% 画布
        runLayout(MultiViewLayout.ONE_PLUS_TWO, focusedSlot = 2) { b ->
            val t2 = b[2]!!
            assertApprox("Focused tile width", expectedCanvasW, t2.width)
            assertApprox("Focused tile height", expectedCanvasH, t2.height)
        }
    }

    @Test
    fun `main window multiview exposes drag handle and caption buttons without clipping at 980dp and poppedOut keeps chrome while popout omits duplicate captions`() {
        var minimized = 0
        var toggledMax = 0
        var closed = 0
        val chrome = WindowChromeActions(
            isMaximized = false,
            onMinimize = { minimized++ },
            onToggleMaximize = { toggledMax++ },
            onClose = { closed++ },
        )

        // 1) 最小主窗宽 980dp - 196dp 侧栏 = 784dp 内容宽：验证左侧全部次级控制键切换为紧凑图标键（零裁切、零消失）、
        //    左右控制区之间留出充足顶栏拖拽空白区，且右侧 - / □ / × 及全部控制键均在可视边界内零裁切
        MultiViewController.resetForTest()
        MultiViewController.setLayout(MultiViewLayout.ONE_PLUS_TWO)
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(784, 640), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    CompositionLocalProvider(LocalWindowChromeActions provides chrome) {
                        MultiViewScreen(isPopoutWindow = false, hostVisible = false)
                    }
                }
            }.use { scene ->
                scene.render()
                val sceneNode = scene.nodeByDescription("场景")
                val qualityNode = scene.nodeByDescription("画质档位")
                val scaleNode = scene.nodeByDescription("完整适应")
                val fillNode = scene.nodeByDescription("填充在播")
                val autoFillNode = scene.nodeByDescription("自动补入")
                val soloNode = scene.nodeByText("单路发声")

                val minNode = scene.nodeByDescription("最小化窗口")
                val maxNode = scene.nodeByDescription("最大化窗口")
                val closeNode = scene.nodeByDescription("关闭窗口")
                val muteNode = scene.nodeByDescription("全局静音")
                val clearNode = scene.nodeByDescription("清空全部格位")
                val drawerNode = scene.nodeByDescription("在播主播列表")
                val popoutNode = scene.nodeByDescription("在独立窗口中打开")

                assertNotNull("Compact scene button must be visible at 784dp", sceneNode)
                assertNotNull("Compact quality button must be visible at 784dp", qualityNode)
                assertNotNull("Compact scale button must be visible at 784dp", scaleNode)
                assertNotNull("Compact fill-live button must be visible at 784dp", fillNode)
                assertNotNull("Compact auto-fill button must be visible at 784dp", autoFillNode)
                assertNotNull("Solo mode chip must be visible at 784dp", soloNode)

                assertNotNull("Main MultiView must render minimize button", minNode)
                assertNotNull("Main MultiView must render maximize button", maxNode)
                assertNotNull("Main MultiView must render close button", closeNode)
                assertNotNull("Mute button must be present", muteNode)
                assertNotNull("Clear button must be present", clearNode)
                assertNotNull("Drawer button must be present", drawerNode)
                assertNotNull("Popout button must be present", popoutNode)

                val soloLeft = soloNode!!.boundsInRoot.left
                for ((name, node) in listOf(
                    "scene" to sceneNode!!,
                    "quality" to qualityNode!!,
                    "scale" to scaleNode!!,
                    "fillLive" to fillNode!!,
                    "autoFill" to autoFillNode!!,
                )) {
                    val r = node.boundsInRoot
                    assertTrue("$name width must be >= 24px at 784dp, got ${r.width}", r.width >= 24f)
                    assertTrue("$name left must be >= 0 at 784dp, got ${r.left}", r.left >= 0f)
                    assertTrue(
                        "$name right (${r.right}) must sit strictly left of solo chip ($soloLeft) without clipping",
                        r.right < soloLeft,
                    )
                }

                val dragGap = soloLeft - autoFillNode!!.boundsInRoot.right
                assertTrue(
                    "Expected generous empty draggable top-bar gap (>= 48px) at 784dp, got $dragGap",
                    dragGap >= 48f,
                )

                for ((name, node) in listOf(
                    "mute" to muteNode!!,
                    "clear" to clearNode!!,
                    "drawer" to drawerNode!!,
                    "popout" to popoutNode!!,
                    "minimize" to minNode!!,
                    "maximize" to maxNode!!,
                    "close" to closeNode!!,
                )) {
                    val r = node.boundsInRoot
                    assertTrue("$name width must be >= 24px, got ${r.width}", r.width >= 24f)
                    assertTrue("$name left must be >= 0, got ${r.left}", r.left >= 0f)
                    assertTrue("$name right must be <= 784px (no clipping), got ${r.right}", r.right <= 784f)
                }
                assertTrue(
                    "Popout icon must sit strictly to the left of minimize caption button",
                    popoutNode!!.boundsInRoot.right < minNode!!.boundsInRoot.left,
                )

                assertTrue(minNode.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                assertTrue(maxNode!!.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                assertTrue(closeNode!!.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            }
        }
        assertEquals(1, minimized)
        assertEquals(1, toggledMax)
        assertEquals(1, closed)

        // 1b) 宽屏 1440dp 内容宽：验证右侧窗控栏贴右无裁切
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1440, 820), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    CompositionLocalProvider(LocalWindowChromeActions provides chrome) {
                        MultiViewScreen(isPopoutWindow = false, hostVisible = false)
                    }
                }
            }.use { scene ->
                scene.render()
                val minNode = scene.nodeByDescription("最小化窗口")!!
                val maxNode = scene.nodeByDescription("最大化窗口")!!
                val closeNode = scene.nodeByDescription("关闭窗口")!!
                val popoutNode = scene.nodeByDescription("在独立窗口中打开")!!
                assertTrue("1440dp close button must sit near far right", closeNode.boundsInRoot.right in 1415f..1440f)
                assertTrue("1440dp popout must sit left of minimize", popoutNode.boundsInRoot.right < minNode.boundsInRoot.left)
                assertTrue("1440dp maximize must sit between min and close", minNode.boundsInRoot.right < maxNode.boundsInRoot.left && maxNode.boundsInRoot.right < closeNode.boundsInRoot.left)
            }
        }

        // 2) poppedOut 占位页仍暴露顶栏拖拽区和 - / □ / × 窗控按键
        MultiViewController.setPoppedOut(true)
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(784, 640), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    CompositionLocalProvider(LocalWindowChromeActions provides chrome) {
                        MultiViewScreen(isPopoutWindow = false, hostVisible = false)
                    }
                }
            }.use { scene ->
                scene.render()
                val minNode = scene.nodeByDescription("最小化窗口")
                val maxNode = scene.nodeByDescription("最大化窗口")
                val closeNode = scene.nodeByDescription("关闭窗口")
                assertNotNull("poppedOut placeholder must render minimize button", minNode)
                assertNotNull("poppedOut placeholder must render maximize button", maxNode)
                assertNotNull("poppedOut placeholder must render close button", closeNode)
                assertTrue(closeNode!!.boundsInRoot.right <= 784f)
            }
        }

        // 3) 独立弹出窗（原生系统标题栏）绝不重复渲染自定义 - / □ / × 按钮
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1000, 640), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    CompositionLocalProvider(LocalWindowChromeActions provides chrome) {
                        MultiViewScreen(isPopoutWindow = true, hostVisible = false)
                    }
                }
            }.use { scene ->
                scene.render()
                assertNull("Popout window must NOT render duplicate minimize button", scene.nodeByDescription("最小化窗口"))
                assertNull("Popout window must NOT render duplicate maximize button", scene.nodeByDescription("最大化窗口"))
                assertNull("Popout window must NOT render duplicate close button", scene.nodeByDescription("关闭窗口"))
            }
        }
    }

    @Test
    fun `multiview top bar blank area triggers double-click maximize without interfering with toolbar controls`() {
        var toggledMax = 0
        val chrome = WindowChromeActions(
            isMaximized = false,
            onMinimize = {},
            onToggleMaximize = { toggledMax++ },
            onClose = {},
        )
        val awtWindow = Window(null).apply { setBounds(100, 100, 1200, 760) }
        val dragScope = object : WindowScope {
            override val window: Window = awtWindow
        }
        try {
            MultiViewController.resetForTest()
            MultiViewController.setLayout(MultiViewLayout.ONE_PLUS_TWO)
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1004, 700), 1f) {
                    LiveRecDesktopTheme(isDark = true) {
                        CompositionLocalProvider(
                            LocalWindowDragScope provides dragScope,
                            LocalWindowChromeActions provides chrome,
                        ) {
                            MultiViewScreen(isPopoutWindow = false, hostVisible = false)
                        }
                    }
                }.use { scene ->
                    scene.render()
                    val muteNode = scene.nodeByDescription("全局静音")!!
                    // 找到右侧音频控制群左侧一段空白拖拽区域（约在 solo chip 左侧的空档处）
                    val blankX = (muteNode.boundsInRoot.left - 110f).coerceIn(580f, 700f)
                    val blankY = 28f
                    scene.pointerDown(Offset(blankX, blankY))
                    scene.pointerUp(Offset(blankX, blankY))
                    Thread.sleep(60)
                    scene.pointerDown(Offset(blankX, blankY))
                    scene.pointerUp(Offset(blankX, blankY))
                    scene.render()
                }
            }
            assertEquals("Double-clicking blank MultiView top bar area at 1004dp must toggle maximize", 1, toggledMax)

            // 最小主窗宽（784dp 内容宽）下左右控制区之间同样存在真实可双击最大化的空白拖拽区
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(784, 640), 1f) {
                    LiveRecDesktopTheme(isDark = true) {
                        CompositionLocalProvider(
                            LocalWindowDragScope provides dragScope,
                            LocalWindowChromeActions provides chrome,
                        ) {
                            MultiViewScreen(isPopoutWindow = false, hostVisible = false)
                        }
                    }
                }.use { scene ->
                    scene.render()
                    val autoFillNode = scene.nodeByDescription("自动补入")!!
                    val soloNode = scene.nodeByText("单路发声")!!
                    val blankX = (autoFillNode.boundsInRoot.right + soloNode.boundsInRoot.left) / 2f
                    val blankY = 28f
                    scene.pointerDown(Offset(blankX, blankY))
                    scene.pointerUp(Offset(blankX, blankY))
                    Thread.sleep(60)
                    scene.pointerDown(Offset(blankX, blankY))
                    scene.pointerUp(Offset(blankX, blankY))
                    scene.render()
                }
            }
            assertEquals("Double-clicking blank MultiView top bar area at 784dp must toggle maximize", 2, toggledMax)
        } finally {
            awtWindow.dispose()
        }
    }

    @Test
    fun `capture full-window multiview screenshots in dark and light themes for visual verification`() {
        val outDir = (System.getProperty("multiview.captures") ?: System.getenv("MULTIVIEW_CAPTURES"))
            ?.takeIf { it.isNotBlank() }
            ?.let(::File)
            ?: return
        outDir.mkdirs()

        val chrome = WindowChromeActions(
            isMaximized = false,
            onMinimize = {},
            onToggleMaximize = {},
            onClose = {},
        )

        val cases = listOf(
            Triple(true, MultiViewLayout.ONE_PLUS_TWO, "multiview-1plus2-dark-1200x760.png"),
            Triple(false, MultiViewLayout.ONE_PLUS_TWO, "multiview-1plus2-light-1200x760.png"),
            Triple(true, MultiViewLayout.GRID_2X2, "multiview-2x2-dark-1200x760.png"),
            Triple(false, MultiViewLayout.GRID_2X2, "multiview-2x2-light-1200x760.png"),
        )
        for ((dark, layout, fileName) in cases) {
            MultiViewController.resetForTest()
            MultiViewController.setLayout(layout)
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1200, 760), 1f) {
                    LiveRecDesktopTheme(isDark = dark) {
                        CompositionLocalProvider(LocalWindowChromeActions provides chrome) {
                            Row(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                                MacSidebar(
                                    selected = NavItem.MULTIVIEW,
                                    onSelect = {},
                                    liveBadge = 5,
                                    recordingBadge = 2,
                                    convertingBadge = 0,
                                    isMonitoring = true,
                                    totalKbps = 8420,
                                    diskFreeBytes = 428_600_000_000L,
                                    diskTotalBytes = 1_000_000_000_000L,
                                    diskRootPath = "E:\\Recordings",
                                    isLowDisk = false,
                                    isDark = dark,
                                    modifier = Modifier.width(196.dp).fillMaxHeight(),
                                )
                                Box(Modifier.width(0.8.dp).fillMaxHeight().background(AppleColors.HairlineBorder))
                                Box(Modifier.weight(1f).fillMaxHeight()) {
                                    MultiViewScreen(isPopoutWindow = false, hostVisible = false)
                                }
                            }
                        }
                    }
                }.use { scene ->
                    scene.render()
                    val img = scene.snapshot()
                    ImageIO.write(img, "png", File(outDir, fileName))
                }
            }
        }

        // 额外截取 980x640 最小宽度主窗 + poppedOut 占位页，验证窄屏零裁切与占位页窗控栏
        MultiViewController.resetForTest()
        MultiViewController.setLayout(MultiViewLayout.ONE_PLUS_TWO)
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(980, 640), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    CompositionLocalProvider(LocalWindowChromeActions provides chrome) {
                        Row(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            MacSidebar(
                                selected = NavItem.MULTIVIEW,
                                onSelect = {},
                                liveBadge = 5,
                                recordingBadge = 2,
                                convertingBadge = 0,
                                isMonitoring = true,
                                totalKbps = 8420,
                                diskFreeBytes = 428_600_000_000L,
                                diskTotalBytes = 1_000_000_000_000L,
                                diskRootPath = "E:\\Recordings",
                                isLowDisk = false,
                                isDark = true,
                                modifier = Modifier.width(196.dp).fillMaxHeight(),
                            )
                            Box(Modifier.width(0.8.dp).fillMaxHeight().background(AppleColors.HairlineBorder))
                            Box(Modifier.weight(1f).fillMaxHeight()) {
                                MultiViewScreen(isPopoutWindow = false, hostVisible = false)
                            }
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                ImageIO.write(scene.snapshot(), "png", File(outDir, "multiview-1plus2-dark-980x640.png"))
            }
        }

        MultiViewController.setPoppedOut(true)
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1200, 760), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    CompositionLocalProvider(LocalWindowChromeActions provides chrome) {
                        Row(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                            MacSidebar(
                                selected = NavItem.MULTIVIEW,
                                onSelect = {},
                                liveBadge = 5,
                                recordingBadge = 2,
                                convertingBadge = 0,
                                isMonitoring = true,
                                totalKbps = 8420,
                                diskFreeBytes = 428_600_000_000L,
                                diskTotalBytes = 1_000_000_000_000L,
                                diskRootPath = "E:\\Recordings",
                                isLowDisk = false,
                                isDark = true,
                                modifier = Modifier.width(196.dp).fillMaxHeight(),
                            )
                            Box(Modifier.width(0.8.dp).fillMaxHeight().background(AppleColors.HairlineBorder))
                            Box(Modifier.weight(1f).fillMaxHeight()) {
                                MultiViewScreen(isPopoutWindow = false, hostVisible = false)
                            }
                        }
                    }
                }
            }.use { scene ->
                scene.render()
                ImageIO.write(scene.snapshot(), "png", File(outDir, "multiview-poppedout-dark-1200x760.png"))
            }
        }
    }
}
