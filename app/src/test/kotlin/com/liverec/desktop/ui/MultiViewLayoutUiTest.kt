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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowScope
import com.liverec.desktop.data.MultiViewLayout
import com.liverec.desktop.data.Streamer
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.monitor.RoomStatus
import com.liverec.desktop.multiview.MultiViewController
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.RoomInfo
import com.liverec.desktop.ui.components.LocalWindowChromeActions
import com.liverec.desktop.ui.components.LocalWindowDragScope
import com.liverec.desktop.ui.components.WindowChromeActions
import com.liverec.desktop.ui.screens.MultiViewScreen
import com.liverec.desktop.ui.screens.multiViewTestStatusesOverride
import com.liverec.desktop.ui.screens.multiViewTestStreamersOverride
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import kotlinx.coroutines.flow.MutableStateFlow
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
        multiViewTestStreamersOverride = null
        multiViewTestStatusesOverride = null
        RoomDirectory.resetForTest()
        MultiViewController.resetForTest()
    }

    @After
    fun tearDown() {
        multiViewTestStreamersOverride = null
        multiViewTestStatusesOverride = null
        RoomDirectory.resetForTest()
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

        // 顶部 56dp 专属标题拖动栏（与侧栏对齐） + 0.7dp 分割线 + 40dp 独立功能条 + 0.7dp 分割线 + 6dp 内边距 → 画布高度约 700 - 97.4 - 12 = 590.6px，宽度 1000 - 12 = 988px
        val expectedCanvasW = sceneW - 12f
        val expectedCanvasH = sceneH - 97.4f - 12f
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

        // 1) 最小主窗宽 980dp - 196dp 侧栏 = 784dp 内容宽：验证顶部 38dp 专属标题拖动条拥有超宽空白拖动区，
        //    下方 40dp 独立功能栏全部次级控制键自动切换为紧凑图标键（零裁切、零消失），且所有窗控键无裁切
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
                val titleNode = scene.nodeByText("多画面监控室")
                val sceneNode = scene.nodeByDescription("场景")
                val qualityNode = scene.nodeByDescription("画质档位")
                val scaleNode = scene.nodeByDescription("完整适应")
                val fillNode = scene.nodeByDescription("填充在播")
                val directorCutNode = scene.nodeByDescription("导播切台")
                val autoFillNode = scene.nodeByDescription("自动补入")
                val soloNode = scene.nodeByText("单路发声")

                val minNode = scene.nodeByDescription("最小化窗口")
                val maxNode = scene.nodeByDescription("最大化窗口")
                val closeNode = scene.nodeByDescription("关闭窗口")
                val muteNode = scene.nodeByDescription("全局静音")
                val clearNode = scene.nodeByDescription("清空全部格位")
                val drawerNode = scene.nodeByDescription("在播主播列表")
                val popoutNode = scene.nodeByDescription("在独立窗口中打开")

                assertNotNull("Dedicated top drag bar must show 多画面监控室 title", titleNode)
                assertNotNull("Compact scene button must be visible at 784dp", sceneNode)
                assertNotNull("Compact quality button must be visible at 784dp", qualityNode)
                assertNotNull("Compact scale button must be visible at 784dp", scaleNode)
                assertNotNull("Compact fill-live button must be visible at 784dp", fillNode)
                assertNotNull("Compact director-cut button must be visible in 1+2 at 784dp", directorCutNode)
                assertNotNull("Compact auto-fill button must be visible at 784dp", autoFillNode)
                assertNotNull("Solo mode chip must be visible at 784dp", soloNode)

                assertNotNull("Main MultiView must render minimize button", minNode)
                assertNotNull("Main MultiView must render maximize button", maxNode)
                assertNotNull("Main MultiView must render close button", closeNode)
                assertNotNull("Mute button must be present", muteNode)
                assertNotNull("Clear button must be present", clearNode)
                assertNotNull("Drawer button must be present", drawerNode)
                assertNotNull("Popout button must be present", popoutNode)

                // 专属 38dp 标题拖动条中，左侧标题与右侧独立窗/窗控按钮之间留出超宽空白（>= 450px）
                val titleDragGap = popoutNode!!.boundsInRoot.left - titleNode!!.boundsInRoot.right
                assertTrue(
                    "Expected wide unobstructed drag span (>= 450px) on title bar at 784dp, got $titleDragGap",
                    titleDragGap >= 450f,
                )
                assertTrue("Title drag bar must sit strictly above controls bar", titleNode.boundsInRoot.bottom <= 57f)
                assertTrue("Controls bar must sit strictly below title drag bar", soloNode!!.boundsInRoot.top >= 56f)

                val soloLeft = soloNode.boundsInRoot.left
                for ((name, node) in listOf(
                    "scene" to sceneNode!!,
                    "quality" to qualityNode!!,
                    "scale" to scaleNode!!,
                    "fillLive" to fillNode!!,
                    "directorCut" to directorCutNode!!,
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

                for ((name, node) in listOf(
                    "mute" to muteNode!!,
                    "clear" to clearNode!!,
                    "drawer" to drawerNode!!,
                    "popout" to popoutNode,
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
                    popoutNode.boundsInRoot.right < minNode!!.boundsInRoot.left,
                )

                assertTrue(minNode.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                assertTrue(maxNode!!.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                assertTrue(closeNode!!.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            }
        }
        assertEquals(1, minimized)
        assertEquals(1, toggledMax)
        assertEquals(1, closed)

        // 1a) 默认主窗宽 1160dp - 196dp 侧栏 = 963dp 内容宽：验证全文字功能胶囊全部展开且零裁切，顶部拖动条空白 >= 620px
        MultiViewController.resetForTest()
        MultiViewController.setLayout(MultiViewLayout.ONE_PLUS_FIVE)
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(963, 720), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    CompositionLocalProvider(LocalWindowChromeActions provides chrome) {
                        MultiViewScreen(isPopoutWindow = false, hostVisible = false)
                    }
                }
            }.use { scene ->
                scene.render()
                val titleNode = scene.nodeByText("多画面监控室")!!
                val popoutNode = scene.nodeByDescription("在独立窗口中打开")!!
                val cutChip = scene.nodeByText("切台")
                val autoChip = scene.nodeByText("自动")
                val soloChip = scene.nodeByText("单路发声")
                assertNotNull("Default 1160dp window must display full text 切台 chip", cutChip)
                assertNotNull("Default 1160dp window must display full text 自动 chip", autoChip)
                assertNotNull("Default 1160dp window must display 单路发声 chip", soloChip)
                assertTrue(
                    "Full text controls bar must not clip into solo chip at 963dp",
                    autoChip!!.boundsInRoot.right < soloChip!!.boundsInRoot.left,
                )
                val titleGap = popoutNode.boundsInRoot.left - titleNode.boundsInRoot.right
                assertTrue("Title drag bar must have >= 620px blank span at default 1160dp window, got $titleGap", titleGap >= 620f)
            }
        }

        // 1c) 单画面布局（SINGLE）无副格，即使开启导播切台也不应显示「切台」按钮与 PGM 角标
        MultiViewController.resetForTest()
        MultiViewController.setLayout(MultiViewLayout.SINGLE)
        MultiViewController.setDirectorCutMode(true)
        SwingUtilities.invokeAndWait {
            TypographyScene(IntSize(1024, 640), 1f) {
                LiveRecDesktopTheme(isDark = true) {
                    CompositionLocalProvider(LocalWindowChromeActions provides chrome) {
                        MultiViewScreen(isPopoutWindow = false, hostVisible = false)
                    }
                }
            }.use { scene ->
                scene.render()
                assertNull("SINGLE layout must not show director-cut chip", scene.nodeByText("切台"))
                assertNull("SINGLE layout must not show PGM badge", scene.nodeByText("PGM"))
            }
        }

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
                    // 双击 38dp 专属标题拖动条正中央的宽阔空白区（y=19）触发最大化
                    val blankX = 500f
                    val blankY = 19f
                    scene.pointerDown(Offset(blankX, blankY))
                    scene.pointerUp(Offset(blankX, blankY))
                    Thread.sleep(60)
                    scene.pointerDown(Offset(blankX, blankY))
                    scene.pointerUp(Offset(blankX, blankY))
                    scene.render()
                }
            }
            assertEquals("Double-clicking blank MultiView top bar area at 1004dp must toggle maximize", 1, toggledMax)

            // 最小主窗宽（784dp 内容宽）下专属标题拖动条正中央同样存在大面积空白区并支持双击最大化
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
                    val blankX = 390f
                    val blankY = 19f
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

    @Test
    fun `drawer mini pass cards and tile nameplates show real RoomDirectory anchor names and filter cleanly`() {
        val sampleStreamers = listOf(
            Streamer(id = "s-bili-1", platform = PlatformId.BILIBILI, roomInput = "23929781", roomId = "23929781", displayName = ""),
            Streamer(id = "s-bili-2", platform = PlatformId.BILIBILI, roomInput = "21669525", roomId = "21669525", displayName = ""),
            Streamer(id = "s-dy-1", platform = PlatformId.DOUYIN, roomInput = "web:241573122489", roomId = "web:241573122489", displayName = ""),
            Streamer(id = "s-huya-1", platform = PlatformId.HUYA, roomInput = "243547", roomId = "243547", displayName = ""),
            Streamer(id = "s-douyu-1", platform = PlatformId.DOUYU, roomInput = "71415", roomId = "71415", displayName = "老陈备注名"),
            Streamer(id = "s-bili-3", platform = PlatformId.BILIBILI, roomInput = "21919321", roomId = "21919321", displayName = ""),
        )
        val now = System.currentTimeMillis()
        RoomDirectory.remember(sampleStreamers[0].sessionKey, RoomInfo(title = "我吃好了", anchorName = "罗太又破防了"), now)
        RoomDirectory.remember(sampleStreamers[1].sessionKey, RoomInfo(title = "崩坏星穹铁道", anchorName = "雨说体育徐静雨"), now)
        RoomDirectory.remember(sampleStreamers[2].sessionKey, RoomInfo(title = "无能的名（三角洲行动）正在直播", anchorName = "无能的名（三角洲行动）"), now)
        RoomDirectory.remember(sampleStreamers[3].sessionKey, RoomInfo(title = "英雄联盟峡谷排位", anchorName = "霸哥"), now)
        RoomDirectory.remember(sampleStreamers[4].sessionKey, RoomInfo(title = "深夜刀塔冲分", anchorName = "YYF"), now)
        RoomDirectory.remember(sampleStreamers[5].sessionKey, RoomInfo(title = "热热手然后师徒杯试训", anchorName = "HiiroVTuber"), now)

        val statusesMap = mapOf(
            "s-bili-1" to RoomStatus("s-bili-1", phase = MonitorPhase.WATCH_ONLY, lastCheckAtMillis = now),
            "s-bili-2" to RoomStatus("s-bili-2", phase = MonitorPhase.WATCH_ONLY, lastCheckAtMillis = now),
            "s-dy-1" to RoomStatus("s-dy-1", phase = MonitorPhase.WATCH_ONLY, lastCheckAtMillis = now),
            "s-huya-1" to RoomStatus("s-huya-1", phase = MonitorPhase.WATCH_ONLY, lastCheckAtMillis = now),
            "s-douyu-1" to RoomStatus("s-douyu-1", phase = MonitorPhase.WAITING, lastCheckAtMillis = now),
            "s-bili-3" to RoomStatus("s-bili-3", phase = MonitorPhase.WAITING, lastCheckAtMillis = now),
        )
        multiViewTestStreamersOverride = MutableStateFlow(sampleStreamers)
        multiViewTestStatusesOverride = MutableStateFlow(statusesMap)

        MultiViewController.resetForTest()
        MultiViewController.setLayout(MultiViewLayout.ONE_PLUS_TWO)
        MultiViewController.setDirectorCutMode(true)
        MultiViewController.assignSlot(0, "s-bili-1")
        MultiViewController.assignSlot(1, "s-bili-2")
        MultiViewController.setSlotPaused(1, true)

        val chrome = WindowChromeActions(
            isMaximized = false,
            onMinimize = {},
            onToggleMaximize = {},
            onClose = {},
        )
        val captureDir = System.getenv("MULTIVIEW_CAPTURES")?.takeIf { it.isNotBlank() }?.let { File(it).apply { mkdirs() } }

        for (dark in listOf(true, false)) {
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1200, 760), 1f) {
                    LiveRecDesktopTheme(isDark = dark) {
                        CompositionLocalProvider(LocalWindowChromeActions provides chrome) {
                            Row(Modifier.fillMaxSize().background(AppleColors.WindowBackground)) {
                                MacSidebar(
                                    selected = NavItem.MULTIVIEW,
                                    onSelect = {},
                                    liveBadge = 4,
                                    recordingBadge = 1,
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
                    // 点击顶栏「在播主播列表」按钮展开右侧「主播上墙」迷你卡片抽屉
                    val drawerBtn = scene.nodeByDescription("在播主播列表")
                    assertNotNull("Expected drawer toggle button", drawerBtn)
                    drawerBtn!!.config[SemanticsActions.OnClick].action?.invoke()
                    scene.render()

                    // 验证迷你卡片和第 1 格画面名牌均展示真实主播昵称，且不退化成纯房间号
                    val allTexts = scene.semanticsNodes().flatMap { n ->
                        n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
                    }
                    assertTrue("Drawer/tile must show real anchor name 罗太又破防了, got $allTexts", "罗太又破防了" in allTexts)
                    assertTrue("Drawer must show real anchor name 雨说体育徐静雨", "雨说体育徐静雨" in allTexts)
                    assertTrue("Drawer must show real anchor name 无能的名（三角洲行动）", "无能的名（三角洲行动）" in allTexts)
                    assertTrue("Drawer must show live room title 崩坏星穹铁道", "崩坏星穹铁道" in allTexts)
                    assertTrue("Assigned streamer card must show 第 1 格 badge", "第 1 格" in allTexts)
                    assertTrue("Hero tile must show PGM badge in director cut mode", "PGM" in allTexts)
                    assertTrue("Paused tile must show 已休眠 badge", "已休眠" in allTexts)
                    assertTrue("Paused tile must show 恢复画面 button", "恢复画面" in allTexts)

                    val cardNode = scene.semanticsNodes().firstOrNull {
                        it.config.getOrNull(SemanticsProperties.TestTag) == "multiview-drawer-card:s-bili-1"
                    }
                    assertNotNull("Expected MiniPlatformPassCard node for s-bili-1", cardNode)
                    assertTrue("Mini card height should be ~104px", abs(cardNode!!.boundsInRoot.height - 104f) <= 2.5f)
                    assertTrue("Mini card width should fit cleanly inside drawer", cardNode.boundsInRoot.width >= 260f)

                    if (captureDir != null) {
                        val suffix = if (dark) "dark" else "light"
                        ImageIO.write(scene.snapshot(), "png", File(captureDir, "multiview-drawer-minicards-$suffix-1200x760.png"))
                    }

                    // 验证搜索框支持按真实主播昵称（而非房间号）过滤迷你卡片
                    val searchNode = scene.semanticsNodes().firstOrNull {
                        it.config.getOrNull(SemanticsProperties.TestTag) == "multiview-drawer-search"
                    }
                    val setTextNode = searchNode?.let { root ->
                        listOf(root).plus(root.children).firstOrNull {
                            it.config.getOrNull(SemanticsActions.SetText) != null
                        }
                    } ?: scene.semanticsNodes().firstOrNull {
                        it.config.getOrNull(SemanticsActions.SetText) != null
                    }
                    assertNotNull("Expected searchable text field inside drawer", setTextNode)
                    setTextNode!!.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("静雨"))
                    scene.render()
                    val filteredTags = scene.semanticsNodes()
                        .mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }
                        .filter { it.startsWith("multiview-drawer-card:") }
                    assertEquals(listOf("multiview-drawer-card:s-bili-2"), filteredTags)

                    // 验证设置自定义备注名后，依然能按 RoomDirectory 真实 anchorName（"YYF"）搜索命中
                    setTextNode.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("YYF"))
                    scene.render()
                    val anchorSearchTags = scene.semanticsNodes()
                        .mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }
                        .filter { it.startsWith("multiview-drawer-card:") }
                    assertEquals(listOf("multiview-drawer-card:s-douyu-1"), anchorSearchTags)
                }
            }
        }
    }
}
