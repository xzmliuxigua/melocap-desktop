package com.liverec.desktop.ui

import com.liverec.desktop.core.AppLog
import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Font
import java.awt.FontMetrics
import java.awt.GradientPaint
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.GraphicsDevice
import java.awt.GraphicsEnvironment
import java.awt.Image
import java.awt.Insets
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.Shape
import java.awt.SystemTray
import java.awt.Toolkit
import java.awt.TrayIcon
import java.awt.Window
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import java.awt.geom.AffineTransform
import java.awt.geom.Arc2D
import java.awt.geom.Area
import java.awt.geom.Ellipse2D
import java.awt.geom.Line2D
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BaseMultiResolutionImage
import java.awt.image.BufferedImage
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.JPanel
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import kotlin.math.ceil

internal enum class TrayIconBadge {
    NONE,
    RECORDING,
    REPLAY,
    PAUSED,
}

internal enum class TrayMenuIcon {
    NONE,
    WINDOW,
    MULTIVIEW,
    PAUSE,
    PLAY,
    REFRESH,
    REPLAY,
    RECORDING_DOT,
    FOLDER,
    SETTINGS,
    POWER,
}

internal enum class TrayBadgeTone {
    NEUTRAL,
    ACCENT,
    RECORDING,
    LIVE,
    WARNING,
}

internal data class TrayHeaderInfo(
    val appName: String = "西瓜录制",
    val subtitle: String = "",
    val statusBadge: String = "",
    val statusColor: Color = Color(0x8E, 0x8E, 0x93),
)

internal sealed interface TrayMenuEntry {
    data class Action(
        val label: String,
        val icon: TrayMenuIcon = TrayMenuIcon.NONE,
        val badgeText: String? = null,
        val badgeTone: TrayBadgeTone = TrayBadgeTone.NEUTRAL,
        val danger: Boolean = false,
        val enabled: Boolean = true,
        val onClick: () -> Unit,
    ) : TrayMenuEntry

    data class SectionHeader(
        val title: String,
    ) : TrayMenuEntry

    data object Separator : TrayMenuEntry
}

/**
 * 计算系统托盘弹窗的安全屏幕坐标：优先置于指针上方（避开任务栏与托盘图标本身），
 * 若顶部空间不足则向下弹出，并严格限制在工作区内。
 */
internal fun computeTrayPopupLocation(
    anchor: Point,
    popupSize: Dimension,
    screenBounds: Rectangle,
    screenInsets: Insets,
    gap: Int = 10,
): Point {
    val edgePad = 4
    val usableLeft = screenBounds.x + screenInsets.left + edgePad
    val usableTop = screenBounds.y + screenInsets.top + edgePad
    val usableRight = screenBounds.x + screenBounds.width - screenInsets.right - edgePad
    val usableBottom = screenBounds.y + screenBounds.height - screenInsets.bottom - edgePad

    val maxX = maxOf(usableLeft, usableRight - popupSize.width)
    val x = (anchor.x - popupSize.width / 2).coerceIn(usableLeft, maxX)

    val maxY = maxOf(usableTop, usableBottom - popupSize.height)
    val aboveY = anchor.y - popupSize.height - gap
    val belowY = anchor.y + gap
    val rawY = when {
        aboveY >= usableTop -> aboveY
        belowY + popupSize.height <= usableBottom -> belowY
        else -> aboveY
    }
    val y = rawY.coerceIn(usableTop, maxY)
    return Point(x, y)
}

/**
 * 基于自绘半透明圆角 Swing 浮窗的系统托盘控制器。
 *
 * 彻底取代 Win32 原生 PopupMenu（中文 tofu 方块）与经典 JPopupMenu（左侧空白槽与生硬直角白框），
 * 对齐桌面端 Windows 11 / macOS 视觉语言：品牌状态头栏、统一矢量图标、右侧状态/热键胶囊、
 * 键盘方向键导航、动态录制红点角标以及深/浅双色主题。
 */
internal class AwtTray(
    private val iconImage: Image,
    private val tooltip: String,
    private val onActivate: () -> Unit,
) {

    @Volatile
    private var trayIcon: TrayIcon? = null

    private var header: TrayHeaderInfo = TrayHeaderInfo(subtitle = "")
    private var isDark: Boolean = true
    private var iconBadge: TrayIconBadge = TrayIconBadge.NONE
    private var entries: List<TrayMenuEntry> = emptyList()
    private var lastFocusDismissedAtMs: Long = 0L
    private var suppressNextRightRelease: Boolean = false
    private var lastPopupAnchor: Point? = null

    private val badgedIcons: Map<TrayIconBadge, Image> by lazy {
        mapOf(
            TrayIconBadge.NONE to iconImage,
            TrayIconBadge.RECORDING to watermelonMultiResolutionIcon(TrayIconBadge.RECORDING),
            TrayIconBadge.REPLAY to watermelonMultiResolutionIcon(TrayIconBadge.REPLAY),
            TrayIconBadge.PAUSED to watermelonMultiResolutionIcon(TrayIconBadge.PAUSED),
        )
    }

    private val popupDialog: JDialog
    private val menuPanel: TrayMenuSurfacePanel
    private val supportsTranslucency: Boolean

    init {
        val ge = GraphicsEnvironment.getLocalGraphicsEnvironment()
        supportsTranslucency = runCatching {
            ge.defaultScreenDevice.isWindowTranslucencySupported(
                GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT,
            )
        }.getOrDefault(false)

        menuPanel = TrayMenuSurfacePanel(
            supportsTranslucency = supportsTranslucency,
            onInvoke = { action ->
                dismissMenu(fromFocusLost = false)
                action()
            },
        )

        popupDialog = JDialog().apply {
            isUndecorated = true
            type = Window.Type.UTILITY
            isAlwaysOnTop = true
            focusableWindowState = true
            if (supportsTranslucency) {
                background = Color(0, 0, 0, 0)
            }
            contentPane = menuPanel
            rootPane.registerKeyboardAction(
                { dismissMenu(fromFocusLost = false) },
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW,
            )
            rootPane.registerKeyboardAction(
                { menuPanel.moveSelection(-1) },
                KeyStroke.getKeyStroke(KeyEvent.VK_UP, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW,
            )
            rootPane.registerKeyboardAction(
                { menuPanel.moveSelection(1) },
                KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW,
            )
            rootPane.registerKeyboardAction(
                { menuPanel.invokeSelected() },
                KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW,
            )
            rootPane.registerKeyboardAction(
                { menuPanel.invokeSelected() },
                KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW,
            )
            addWindowFocusListener(object : WindowFocusListener {
                override fun windowGainedFocus(e: WindowEvent) {}
                override fun windowLostFocus(e: WindowEvent) {
                    dismissMenu(fromFocusLost = true)
                }
            })
        }
    }

    fun update(
        tooltip: String,
        items: List<Pair<String, () -> Unit>?>,
    ) {
        update(
            tooltip = tooltip,
            header = header,
            isDark = isDark,
            iconBadge = iconBadge,
            items = items.map { entry ->
                if (entry == null) TrayMenuEntry.Separator
                else TrayMenuEntry.Action(
                    label = entry.first,
                    danger = entry.first.contains("退出"),
                    onClick = entry.second,
                )
            },
        )
    }

    fun update(
        tooltip: String,
        statusText: String,
        statusColor: Color,
        isDark: Boolean,
        items: List<TrayMenuEntry>,
    ) {
        update(
            tooltip = tooltip,
            header = TrayHeaderInfo(
                appName = "西瓜录制",
                subtitle = statusText,
                statusBadge = "",
                statusColor = statusColor,
            ),
            isDark = isDark,
            iconBadge = TrayIconBadge.NONE,
            items = items,
        )
    }

    fun update(
        tooltip: String,
        header: TrayHeaderInfo,
        isDark: Boolean,
        iconBadge: TrayIconBadge = TrayIconBadge.NONE,
        items: List<TrayMenuEntry>,
    ) {
        val task = Runnable {
            val tray = ensureTrayIcon() ?: return@Runnable
            tray.toolTip = tooltip
            if (this.iconBadge != iconBadge) {
                this.iconBadge = iconBadge
                runCatching { tray.image = badgedIcons[iconBadge] ?: iconImage }
            }
            this.header = header
            this.isDark = isDark
            this.entries = items
            menuPanel.updateState(header, isDark, items)
            if (popupDialog.isVisible) {
                popupDialog.pack()
                lastPopupAnchor?.let { repositionPopupOnEdt(it) }
            }
        }

        if (SwingUtilities.isEventDispatchThread()) {
            task.run()
        } else {
            SwingUtilities.invokeLater(task)
        }
    }

    private fun ensureTrayIcon(): TrayIcon? {
        trayIcon?.let { return it }

        if (!SystemTray.isSupported()) {
            AppLog.w(TAG, "系统不支持托盘，跳过")
            return null
        }

        val created = TrayIcon(iconImage, tooltip).apply {
            isImageAutoSize = true
            addMouseListener(object : MouseAdapter() {
                override fun mousePressed(e: MouseEvent) {
                    if (e.isPopupTrigger || e.button == MouseEvent.BUTTON3) {
                        // 右键按下瞬间窗口会立即失焦触发 dismissMenu；在此刻记账，即使长按 >220ms 再松手也不重弹
                        suppressNextRightRelease = popupDialog.isVisible ||
                            (System.currentTimeMillis() - lastFocusDismissedAtMs < 260L)
                        if (popupDialog.isVisible) {
                            dismissMenu(fromFocusLost = false)
                        }
                    }
                }

                override fun mouseReleased(e: MouseEvent) {
                    if (e.isPopupTrigger || e.button == MouseEvent.BUTTON3) {
                        if (suppressNextRightRelease) {
                            suppressNextRightRelease = false
                            lastFocusDismissedAtMs = 0L
                            return
                        }
                        toggleMenu()
                    } else if (e.button == MouseEvent.BUTTON1) {
                        suppressNextRightRelease = false
                        dismissMenu(fromFocusLost = false)
                        onActivate()
                    }
                }
            })
        }

        return try {
            SystemTray.getSystemTray().add(created)
            trayIcon = created
            created
        } catch (e: Exception) {
            AppLog.w(TAG, "添加托盘图标失败：${e.message}")
            null
        }
    }

    private fun toggleMenu() {
        SwingUtilities.invokeLater {
            // 若浮窗正打开或刚因右键点击托盘失焦收起（220ms 内），二次右键直接收起不闪烁重弹
            if (popupDialog.isVisible) {
                dismissMenu(fromFocusLost = false)
                return@invokeLater
            }
            if (System.currentTimeMillis() - lastFocusDismissedAtMs < 220L) {
                lastFocusDismissedAtMs = 0L
                return@invokeLater
            }
            showMenuOnEdt()
        }
    }

    private fun showMenuOnEdt() {
        menuPanel.updateState(header, isDark, entries)
        menuPanel.clearInteraction()
        popupDialog.pack()

        val anchor = MouseInfo.getPointerInfo()?.location ?: Point(0, 0)
        lastPopupAnchor = anchor
        repositionPopupOnEdt(anchor)
        popupDialog.isVisible = true
        popupDialog.toFront()
        popupDialog.requestFocus()
    }

    private fun repositionPopupOnEdt(anchor: Point) {
        val ge = GraphicsEnvironment.getLocalGraphicsEnvironment()
        val config = ge.screenDevices
            .map { it.defaultConfiguration }
            .firstOrNull { it.bounds.contains(anchor) }
            ?: ge.defaultScreenDevice.defaultConfiguration
        val bounds = config.bounds
        val insets = runCatching { Toolkit.getDefaultToolkit().getScreenInsets(config) }
            .getOrElse { Insets(0, 0, 48, 0) }

        val loc = computeTrayPopupLocation(
            anchor = anchor,
            popupSize = popupDialog.size,
            screenBounds = bounds,
            screenInsets = insets,
        )
        popupDialog.location = loc
    }

    private fun dismissMenu(fromFocusLost: Boolean) {
        if (popupDialog.isVisible) {
            popupDialog.isVisible = false
            if (fromFocusLost) {
                lastFocusDismissedAtMs = System.currentTimeMillis()
            }
        }
        menuPanel.clearInteraction()
    }

    fun notify(title: String, message: String) {
        val task = Runnable {
            runCatching {
                trayIcon?.displayMessage(title, message, TrayIcon.MessageType.INFO)
            }.onFailure { AppLog.w(TAG, "托盘通知失败：${it.message}") }
        }
        if (SwingUtilities.isEventDispatchThread()) task.run() else SwingUtilities.invokeLater(task)
    }

    fun remove() {
        val task = Runnable {
            dismissMenu(fromFocusLost = false)
            runCatching { popupDialog.dispose() }
            val tray = trayIcon ?: return@Runnable
            trayIcon = null
            runCatching { SystemTray.getSystemTray().remove(tray) }
        }
        if (SwingUtilities.isEventDispatchThread()) task.run() else SwingUtilities.invokeLater(task)
    }

    companion object {
        private const val TAG = "AwtTray"

        private const val DEFAULT_FONT_PROBE =
            "西瓜录制显示主窗口隐藏到托盘暂停监控恢复监控退出程序正在录制自动调度中多画面监控室打开设置"

        internal fun resolveMenuFont(
            size: Float,
            style: Int = Font.PLAIN,
            sampleText: String = DEFAULT_FONT_PROBE,
        ): Font {
            val pt = size.toInt().coerceAtLeast(10)
            val probe = sampleText.ifBlank { DEFAULT_FONT_PROBE }
            for (name in listOf("Microsoft YaHei UI", "Malgun Gothic", "Yu Gothic UI", "Segoe UI", Font.DIALOG)) {
                val f = Font(name, style, pt).deriveFont(style, size)
                if (f.canDisplayUpTo(probe) == -1) {
                    return f
                }
            }
            return Font(Font.DIALOG, style, pt).deriveFont(style, size)
        }

        fun watermelonMultiResolutionIcon(badge: TrayIconBadge = TrayIconBadge.NONE): Image {
            val images = listOf(16, 20, 24, 32, 48, 64).map { watermelonIcon(it, badge) }
            return BaseMultiResolutionImage(*images.toTypedArray())
        }

        fun watermelonIcon(size: Int, badge: TrayIconBadge = TrayIconBadge.NONE): Image {
            val img = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
            val g = img.createGraphics()
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)

                val s = size.toDouble()
                val arc = s * 0.44
                g.color = Color(0x1A, 0x1B, 0x22)
                g.fill(RoundRectangle2D.Double(0.0, 0.0, s, s, arc, arc))

                // 使用略放大的内部视窗（82 替代 108）使半月瓜瓤在 16-24px 小托盘格下保持约 78% 饱满辨识度
                val scale = s / 82.0
                val savedTransform = g.transform
                val tx = AffineTransform()
                tx.translate(s / 2.0, s / 2.0)
                tx.scale(scale, scale)
                tx.rotate(Math.toRadians(-26.0))
                tx.translate(-54.0, -54.0)
                g.transform(tx)

                // Java2D Arc2D 正角为逆时针，因此向下凸起的半月弧使用 0° 顺时针扫 -180°
                g.color = Color(0x20, 0xB4, 0x38)
                g.fill(Arc2D.Double(25.0, 15.0, 58.0, 58.0, 0.0, -180.0, Arc2D.CHORD))

                g.color = Color(0xF2, 0xF2, 0xF5)
                g.fill(Arc2D.Double(28.5, 18.5, 51.0, 51.0, 0.0, -180.0, Arc2D.CHORD))

                g.color = Color(0xFF, 0x45, 0x3A)
                g.fill(Arc2D.Double(31.5, 21.5, 45.0, 45.0, 0.0, -180.0, Arc2D.CHORD))

                g.color = Color(0x1A, 0x1B, 0x22)
                for ((cx, cy) in listOf(44.0 to 54.3, 64.0 to 54.3, 54.0 to 60.3)) {
                    g.fill(Ellipse2D.Double(cx - 2.3, cy - 3.4, 4.6, 6.8))
                }
                g.transform = savedTransform

                // 动态状态角标（录制红点 / 回放蓝点 / 暂停琥珀点）
                if (badge != TrayIconBadge.NONE) {
                    val dotColor = when (badge) {
                        TrayIconBadge.RECORDING -> Color(0xFF, 0x3B, 0x30)
                        TrayIconBadge.REPLAY -> Color(0x0A, 0x84, 0xFF)
                        TrayIconBadge.PAUSED -> Color(0xFF, 0x9F, 0x0A)
                        TrayIconBadge.NONE -> Color.WHITE
                    }
                    val dotD = (s * 0.30).coerceAtLeast(4.8)
                    val ringPad = (s * 0.06).coerceAtLeast(1.1)
                    val cx = s - dotD / 2.0 - ringPad
                    val cy = s - dotD / 2.0 - ringPad
                    g.color = Color(0x14, 0x15, 0x1B)
                    g.fill(
                        Ellipse2D.Double(
                            cx - dotD / 2.0 - ringPad,
                            cy - dotD / 2.0 - ringPad,
                            dotD + ringPad * 2.0,
                            dotD + ringPad * 2.0,
                        ),
                    )
                    g.color = dotColor
                    g.fill(Ellipse2D.Double(cx - dotD / 2.0, cy - dotD / 2.0, dotD, dotD))
                }
            } finally {
                g.dispose()
            }
            return img
        }
    }
}

/**
 * 自绘系统托盘浮层内容面板（品牌头栏 + 矢量图标 + 胶囊徽标 + 键盘导航 + 双主题精绘）。
 */
internal class TrayMenuSurfacePanel(
    private val supportsTranslucency: Boolean = true,
    private val onInvoke: (() -> Unit) -> Unit = {},
) : JPanel() {

    private data class LayoutRow(
        val rect: Rectangle,
        val entry: TrayMenuEntry,
    )

    private var header: TrayHeaderInfo = TrayHeaderInfo()
    private var isDark: Boolean = true
    private var entries: List<TrayMenuEntry> = emptyList()
    private var rows: List<LayoutRow> = emptyList()
    private var activeIndex: Int = -1
    private var pressedIndex: Int = -1
    private var hasAnyIcon: Boolean = false

    private var titleFont = AwtTray.resolveMenuFont(13f, Font.BOLD)
    private var subtitleFont = AwtTray.resolveMenuFont(11f, Font.PLAIN)
    private var statusBadgeFont = AwtTray.resolveMenuFont(10.5f, Font.BOLD)
    private var sectionFont = AwtTray.resolveMenuFont(10.5f, Font.BOLD)
    private var itemFont = AwtTray.resolveMenuFont(12.5f, Font.PLAIN)
    private var itemBadgeFont = AwtTray.resolveMenuFont(10.5f, Font.PLAIN)
    private var activeFontFamily: String = titleFont.family

    private val brandIconImage: Image by lazy { AwtTray.watermelonIcon(48) }

    private val halo = if (supportsTranslucency) 10 else 0
    private val cardRadius = if (supportsTranslucency) 12.0 else 0.0
    private val headerHeight = 54
    private val actionHeight = 34
    private val sectionHeight = 22
    private val sepHeight = 11
    private val bodyPadTop = 6
    private val bodyPadBottom = 7
    private val cardInsetH = 14
    private val hoverInsetH = 6
    private val iconBoxSize = 15
    private val iconGap = 10
    private val minCardWidth = 256
    private val maxCardWidth = 340

    init {
        isOpaque = !supportsTranslucency
        val mouseAdapter = object : MouseAdapter() {
            override fun mouseMoved(e: MouseEvent) {
                updateActive(findEnabledActionIndex(e.point))
            }

            override fun mouseExited(e: MouseEvent) {
                pressedIndex = -1
                updateActive(-1)
            }

            override fun mousePressed(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e)) return
                val idx = findEnabledActionIndex(e.point)
                pressedIndex = idx
                updateActive(idx)
                repaint()
            }

            override fun mouseReleased(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e)) return
                val idx = findEnabledActionIndex(e.point)
                val wasPressed = pressedIndex
                pressedIndex = -1
                repaint()
                if (idx >= 0 && wasPressed == idx) {
                    val action = rows.getOrNull(idx)?.entry as? TrayMenuEntry.Action ?: return
                    if (action.enabled) {
                        onInvoke(action.onClick)
                    }
                }
            }
        }
        addMouseListener(mouseAdapter)
        addMouseMotionListener(mouseAdapter)
    }

    fun updateState(
        statusText: String,
        statusColor: Color,
        isDark: Boolean,
        items: List<TrayMenuEntry>,
    ) {
        updateState(
            header = TrayHeaderInfo(
                appName = "西瓜录制",
                subtitle = statusText,
                statusBadge = "",
                statusColor = statusColor,
            ),
            isDark = isDark,
            items = items,
        )
    }

    fun updateState(
        header: TrayHeaderInfo,
        isDark: Boolean,
        items: List<TrayMenuEntry>,
    ) {
        val previouslySelectedLabel = (entries.getOrNull(activeIndex) as? TrayMenuEntry.Action)?.label
        this.header = header
        this.isDark = isDark
        this.entries = items
        this.hasAnyIcon = items.any { it is TrayMenuEntry.Action && it.icon != TrayMenuIcon.NONE }
        refreshFontsForCurrentText(header, items)
        activeIndex = if (previouslySelectedLabel != null) {
            items.indexOfFirst { it is TrayMenuEntry.Action && it.enabled && it.label == previouslySelectedLabel }
        } else {
            -1
        }
        pressedIndex = -1
        recomputeLayout()
        revalidate()
        repaint()
    }

    internal fun activeFontFamilyForTest(): String = activeFontFamily

    private fun refreshFontsForCurrentText(header: TrayHeaderInfo, items: List<TrayMenuEntry>) {
        val sample = buildString {
            append(header.appName)
            append(header.subtitle)
            append(header.statusBadge)
            for (entry in items) {
                when (entry) {
                    is TrayMenuEntry.Action -> {
                        append(entry.label)
                        if (!entry.badgeText.isNullOrBlank()) append(entry.badgeText)
                    }
                    is TrayMenuEntry.SectionHeader -> append(entry.title)
                    TrayMenuEntry.Separator -> Unit
                }
            }
        }
        val probe = sample.ifBlank { "MeloCap" }
        if (itemFont.canDisplayUpTo(probe) == -1) return
        val resolvedTitle = AwtTray.resolveMenuFont(13f, Font.BOLD, probe)
        activeFontFamily = resolvedTitle.family
        titleFont = resolvedTitle
        subtitleFont = AwtTray.resolveMenuFont(11f, Font.PLAIN, probe)
        statusBadgeFont = AwtTray.resolveMenuFont(10.5f, Font.BOLD, probe)
        sectionFont = AwtTray.resolveMenuFont(10.5f, Font.BOLD, probe)
        itemFont = AwtTray.resolveMenuFont(12.5f, Font.PLAIN, probe)
        itemBadgeFont = AwtTray.resolveMenuFont(10.5f, Font.PLAIN, probe)
    }

    fun clearHover() = clearInteraction()

    fun clearInteraction() {
        pressedIndex = -1
        updateActive(-1)
    }

    internal fun activeActionIndexForTest(): Int = activeIndex

    internal fun moveSelection(delta: Int) {
        val enabledIndices = rows.mapIndexedNotNull { idx, row ->
            val act = row.entry as? TrayMenuEntry.Action
            if (act != null && act.enabled) idx else null
        }
        if (enabledIndices.isEmpty()) return
        val currentPos = enabledIndices.indexOf(activeIndex)
        val nextIdx = when {
            currentPos < 0 -> if (delta >= 0) enabledIndices.first() else enabledIndices.last()
            else -> enabledIndices[(currentPos + delta).mod(enabledIndices.size)]
        }
        pressedIndex = -1
        updateActive(nextIdx)
    }

    internal fun invokeSelected(): Boolean {
        val action = rows.getOrNull(activeIndex)?.entry as? TrayMenuEntry.Action ?: return false
        if (!action.enabled) return false
        onInvoke(action.onClick)
        return true
    }

    private fun updateActive(next: Int) {
        if (activeIndex == next) return
        activeIndex = next
        cursor = if (next >= 0) Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) else Cursor.getDefaultCursor()
        repaint()
    }

    private fun findEnabledActionIndex(p: Point): Int =
        rows.indexOfFirst { row ->
            val act = row.entry as? TrayMenuEntry.Action
            act != null && act.enabled && row.rect.contains(p)
        }

    private fun hasHeader(): Boolean =
        header.appName.isNotBlank() || header.subtitle.isNotBlank() || header.statusBadge.isNotBlank()

    private fun recomputeLayout(): Dimension {
        val titleFm = getFontMetrics(titleFont)
        val subFm = getFontMetrics(subtitleFont)
        val statusFm = getFontMetrics(statusBadgeFont)
        val itemFm = getFontMetrics(itemFont)
        val badgeFm = getFontMetrics(itemBadgeFont)

        val statusPillWidth = if (header.statusBadge.isNotBlank()) {
            statusFm.stringWidth(header.statusBadge) + 28
        } else {
            0
        }
        val titleLineWidth = titleFm.stringWidth(header.appName) + (if (statusPillWidth > 0) statusPillWidth + 14 else 0)
        val subLineWidth = if (header.subtitle.isNotBlank()) subFm.stringWidth(header.subtitle) else 0
        val headerContentWidth = if (hasHeader()) {
            cardInsetH * 2 + 26 + 10 + maxOf(titleLineWidth, subLineWidth)
        } else {
            0
        }

        val iconReserve = if (hasAnyIcon) iconBoxSize + iconGap else 0
        val maxActionWidth = entries.filterIsInstance<TrayMenuEntry.Action>().maxOfOrNull { act ->
            val labelW = itemFm.stringWidth(act.label)
            val badgeW = act.badgeText?.takeIf { it.isNotBlank() }?.let { badgeFm.stringWidth(it) + 24 } ?: 0
            cardInsetH * 2 + iconReserve + labelW + badgeW
        } ?: 0

        val cardWidth = maxOf(minCardWidth, headerContentWidth, maxActionWidth).coerceAtMost(maxCardWidth)

        var y = halo
        if (hasHeader()) {
            y += headerHeight + 1
        }
        y += bodyPadTop

        val built = ArrayList<LayoutRow>(entries.size)
        for (entry in entries) {
            val h = when (entry) {
                TrayMenuEntry.Separator -> sepHeight
                is TrayMenuEntry.SectionHeader -> sectionHeight
                is TrayMenuEntry.Action -> actionHeight
            }
            built += LayoutRow(
                rect = Rectangle(halo + hoverInsetH, y, cardWidth - hoverInsetH * 2, h),
                entry = entry,
            )
            y += h
        }
        y += bodyPadBottom
        val cardHeight = y - halo
        rows = built
        val totalSize = Dimension(cardWidth + halo * 2, cardHeight + halo * 2)
        preferredSize = totalSize
        return totalSize
    }

    override fun getPreferredSize(): Dimension = recomputeLayout()

    override fun paintComponent(g: Graphics) {
        val g2 = (g.create() as Graphics2D)
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)

            val w = width
            val h = height
            if (supportsTranslucency) {
                g2.composite = AlphaComposite.Clear
                g2.fillRect(0, 0, w, h)
                g2.composite = AlphaComposite.SrcOver
            }

            val cardX = halo.toDouble()
            val cardY = halo.toDouble()
            val cardW = (w - halo * 2).toDouble().coerceAtLeast(1.0)
            val cardH = (h - halo * 2).toDouble().coerceAtLeast(1.0)

            // 柔和多层投影
            if (supportsTranslucency && halo > 0) {
                val shadowPasses = listOf(
                    Triple(5, 3.0, if (isDark) 20 else 10),
                    Triple(3, 2.5, if (isDark) 36 else 18),
                    Triple(2, 1.5, if (isDark) 52 else 26),
                    Triple(1, 1.0, if (isDark) 68 else 34),
                )
                for ((expand, dy, alpha) in shadowPasses) {
                    g2.color = Color(0, 0, 0, alpha)
                    val sr = cardRadius + expand * 0.8
                    g2.fill(
                        RoundRectangle2D.Double(
                            cardX - expand,
                            cardY - expand + dy,
                            cardW + expand * 2,
                            cardH + expand * 2,
                            sr * 2,
                            sr * 2,
                        ),
                    )
                }
            }

            val cardTopBg = if (isDark) Color(0x22, 0x23, 0x2A) else Color(0xFF, 0xFF, 0xFF)
            val cardBottomBg = if (isDark) Color(0x1C, 0x1D, 0x23) else Color(0xFA, 0xFB, 0xFD)
            val headerBg = if (isDark) Color(0x28, 0x2A, 0x33) else Color(0xF4, 0xF5, 0xF9)
            val cardBorder = if (isDark) Color(0x3E, 0x40, 0x4E) else Color(0xD6, 0xD8, 0xE2)
            val topSheen = if (isDark) Color(255, 255, 255, 22) else Color(255, 255, 255, 210)
            val headerDivider = if (isDark) Color(0x34, 0x36, 0x42) else Color(0xE6, 0xE8, 0xF0)
            val dividerColor = if (isDark) Color(255, 255, 255, 18) else Color(0xEB, 0xEC, 0xF0)

            val textPrimary = if (isDark) Color(0xF5, 0xF6, 0xFA) else Color(0x1A, 0x1B, 0x22)
            val textSecondary = if (isDark) Color(0x9D, 0xA0, 0xAE) else Color(0x66, 0x69, 0x77)
            val textDisabled = if (isDark) Color(0x63, 0x66, 0x75) else Color(0xA2, 0xA6, 0xB5)
            val iconDefault = if (isDark) Color(0xB8, 0xBC, 0xCB) else Color(0x52, 0x55, 0x63)
            val iconActive = if (isDark) Color(0xFF, 0xFF, 0xFF) else Color(0x1A, 0x1B, 0x22)

            val hoverBg = if (isDark) Color(255, 255, 255, 18) else Color(0xEE, 0xF0, 0xF6)
            val pressedBg = if (isDark) Color(255, 255, 255, 30) else Color(0xE3, 0xE6, 0xF0)
            val dangerRed = if (isDark) Color(0xFF, 0x5A, 0x52) else Color(0xDC, 0x26, 0x26)
            val dangerHoverBg = if (isDark) Color(0xFF, 0x45, 0x3A, 38) else Color(0xEF, 0x44, 0x44, 22)
            val dangerPressedBg = if (isDark) Color(0xFF, 0x45, 0x3A, 56) else Color(0xEF, 0x44, 0x44, 38)

            val cardShape = RoundRectangle2D.Double(cardX, cardY, cardW, cardH, cardRadius * 2, cardRadius * 2)

            // 1. 卡片主体渐变填充
            g2.paint = GradientPaint(
                0f, cardY.toFloat(), cardTopBg,
                0f, (cardY + cardH).toFloat(), cardBottomBg,
            )
            g2.fill(cardShape)

            // 2. 顶部品牌状态头栏（裁剪在卡片圆角内部）
            if (hasHeader()) {
                val savedClip = g2.clip
                val headerRect = Rectangle2D.Double(cardX, cardY, cardW, headerHeight.toDouble())
                val headerArea = Area(cardShape).apply { intersect(Area(headerRect)) }
                g2.color = headerBg
                g2.fill(headerArea)

                // 头栏底部分割线
                g2.color = headerDivider
                g2.fillRect(halo, halo + headerHeight, ceil(cardW).toInt(), 1)

                // 左侧 26x26 品牌西瓜图标
                val brandSize = 26
                val brandX = halo + cardInsetH
                val brandY = halo + (headerHeight - brandSize) / 2
                g2.drawImage(brandIconImage, brandX, brandY, brandSize, brandSize, null)

                // 右侧状态胶囊徽标（若配置了 statusBadge）
                val badgeRightX = halo + cardW.toInt() - cardInsetH
                var badgeLeftX = badgeRightX
                val statusColor = header.statusColor
                if (header.statusBadge.isNotBlank()) {
                    g2.font = statusBadgeFont
                    val sfm = g2.fontMetrics
                    val textW = sfm.stringWidth(header.statusBadge)
                    val pillH = 20
                    val pillW = textW + 24
                    val pillX = badgeRightX - pillW
                    val pillY = halo + 10
                    badgeLeftX = pillX - 8

                    val pillBg = Color(statusColor.red, statusColor.green, statusColor.blue, if (isDark) 34 else 22)
                    val pillBorder = Color(statusColor.red, statusColor.green, statusColor.blue, if (isDark) 82 else 64)
                    val pillShape = RoundRectangle2D.Double(pillX.toDouble(), pillY.toDouble(), pillW.toDouble(), pillH.toDouble(), 10.0, 10.0)
                    g2.color = pillBg
                    g2.fill(pillShape)
                    g2.color = pillBorder
                    g2.stroke = BasicStroke(0.9f)
                    g2.draw(pillShape)

                    // 光晕小圆点
                    val dotCx = pillX + 9.5
                    val dotCy = pillY + pillH / 2.0
                    g2.color = Color(statusColor.red, statusColor.green, statusColor.blue, 60)
                    g2.fill(Ellipse2D.Double(dotCx - 4.2, dotCy - 4.2, 8.4, 8.4))
                    g2.color = statusColor
                    g2.fill(Ellipse2D.Double(dotCx - 2.4, dotCy - 2.4, 4.8, 4.8))

                    g2.color = if (isDark) blendTowardsWhite(statusColor, 0.35f) else darkenColor(statusColor, 0.15f)
                    val badgeTextY = centeredTextBaseline(pillY, pillH, sfm)
                    g2.drawString(header.statusBadge, (pillX + 16).toFloat(), badgeTextY)
                }

                // 中间标题 + 副标题
                val textStartX = brandX + brandSize + 10
                val titleMaxW = (badgeLeftX - textStartX).coerceAtLeast(48)
                val subMaxW = (badgeRightX - textStartX).coerceAtLeast(60)

                if (header.subtitle.isNotBlank()) {
                    g2.font = titleFont
                    val tfm = g2.fontMetrics
                    g2.color = textPrimary
                    val titleStr = ellipsize(header.appName, tfm, titleMaxW)
                    g2.drawString(titleStr, textStartX.toFloat(), centeredTextBaseline(halo + 8, 20, tfm))

                    g2.font = subtitleFont
                    val sfm = g2.fontMetrics
                    var subStartX = textStartX
                    // 若没有右侧胶囊，则在副标题前保留经典发光状态圆点
                    if (header.statusBadge.isBlank()) {
                        val dotCx = subStartX + 3.5
                        val dotCy = halo + 36.5
                        g2.color = Color(statusColor.red, statusColor.green, statusColor.blue, 55)
                        g2.fill(Ellipse2D.Double(dotCx - 4.5, dotCy - 4.5, 9.0, 9.0))
                        g2.color = statusColor
                        g2.fill(Ellipse2D.Double(dotCx - 2.6, dotCy - 2.6, 5.2, 5.2))
                        subStartX += 11
                    }
                    g2.color = textSecondary
                    val subStr = ellipsize(header.subtitle, sfm, (badgeRightX - subStartX).coerceAtLeast(40))
                    g2.drawString(subStr, subStartX.toFloat(), centeredTextBaseline(halo + 28, 18, sfm))
                } else {
                    g2.font = titleFont
                    val tfm = g2.fontMetrics
                    g2.color = textPrimary
                    val titleStr = ellipsize(header.appName, tfm, titleMaxW)
                    g2.drawString(titleStr, textStartX.toFloat(), centeredTextBaseline(halo, headerHeight, tfm))
                }
                g2.clip = savedClip
            }

            // 3. 菜单主体行
            val iconReserve = if (hasAnyIcon) iconBoxSize + iconGap else 0
            rows.forEachIndexed { idx, row ->
                when (val entry = row.entry) {
                    TrayMenuEntry.Separator -> {
                        val lineY = row.rect.y + row.rect.height / 2
                        g2.color = dividerColor
                        g2.fillRect(halo + cardInsetH, lineY, ceil(cardW).toInt() - cardInsetH * 2, 1)
                    }
                    is TrayMenuEntry.SectionHeader -> {
                        g2.font = sectionFont
                        val sfm = g2.fontMetrics
                        g2.color = textSecondary
                        val baseY = centeredTextBaseline(row.rect.y, row.rect.height, sfm)
                        val title = ellipsize(entry.title, sfm, row.rect.width - 16)
                        g2.drawString(title, (halo + cardInsetH).toFloat(), baseY)
                    }
                    is TrayMenuEntry.Action -> {
                        val isActive = idx == activeIndex && entry.enabled
                        val isPressed = idx == pressedIndex && entry.enabled

                        if (isActive || isPressed) {
                            g2.color = when {
                                entry.danger && isPressed -> dangerPressedBg
                                entry.danger -> dangerHoverBg
                                isPressed -> pressedBg
                                else -> hoverBg
                            }
                            g2.fill(
                                RoundRectangle2D.Double(
                                    row.rect.x.toDouble(),
                                    row.rect.y.toDouble(),
                                    row.rect.width.toDouble(),
                                    row.rect.height.toDouble(),
                                    16.0,
                                    16.0,
                                ),
                            )
                        }

                        // 右侧状态/热键胶囊
                        val rightEdge = halo + cardW.toInt() - cardInsetH
                        var labelRightLimit = rightEdge
                        val badgeText = entry.badgeText?.takeIf { it.isNotBlank() }
                        if (badgeText != null) {
                            g2.font = itemBadgeFont
                            val bfm = g2.fontMetrics
                            val bTextW = bfm.stringWidth(badgeText)
                            val bPadH = 7
                            val bW = bTextW + bPadH * 2
                            val bH = 18
                            val bX = rightEdge - bW
                            val bY = row.rect.y + (row.rect.height - bH) / 2
                            labelRightLimit = bX - 8

                            val (bBg, bFg, bBorder) = resolveBadgePalette(entry.badgeTone, isDark, entry.enabled)
                            val bShape = RoundRectangle2D.Double(bX.toDouble(), bY.toDouble(), bW.toDouble(), bH.toDouble(), 10.0, 10.0)
                            g2.color = bBg
                            g2.fill(bShape)
                            if (bBorder != null) {
                                g2.color = bBorder
                                g2.stroke = BasicStroke(0.8f)
                                g2.draw(bShape)
                            }
                            g2.color = bFg
                            g2.drawString(badgeText, (bX + bPadH).toFloat(), centeredTextBaseline(bY, bH, bfm))
                        }

                        // 左侧矢量图标
                        val iconColor = when {
                            !entry.enabled -> textDisabled
                            entry.danger -> dangerRed
                            entry.icon == TrayMenuIcon.RECORDING_DOT -> Color(0xFF, 0x45, 0x3A)
                            isActive -> iconActive
                            else -> iconDefault
                        }
                        if (entry.icon != TrayMenuIcon.NONE) {
                            val ix = halo + cardInsetH
                            val iy = row.rect.y + (row.rect.height - iconBoxSize) / 2
                            drawVectorIcon(g2, entry.icon, ix.toDouble(), iy.toDouble(), iconBoxSize.toDouble(), iconColor)
                        }

                        // 文本标签
                        g2.font = itemFont
                        val fm = g2.fontMetrics
                        val textX = halo + cardInsetH + iconReserve
                        val maxLabelW = (labelRightLimit - textX).coerceAtLeast(36)
                        val labelStr = ellipsize(entry.label, fm, maxLabelW)
                        g2.color = when {
                            !entry.enabled -> textDisabled
                            entry.danger -> dangerRed
                            else -> textPrimary
                        }
                        g2.drawString(labelStr, textX.toFloat(), centeredTextBaseline(row.rect.y, row.rect.height, fm))
                    }
                }
            }

            // 4. 顶部 1px 内高光与清晰外描边
            val oldClip = g2.clip
            g2.clip = cardShape
            g2.color = topSheen
            g2.stroke = BasicStroke(1f)
            g2.draw(Line2D.Double(cardX + 1.0, cardY + 1.0, cardX + cardW - 1.0, cardY + 1.0))
            g2.clip = oldClip

            g2.color = cardBorder
            g2.stroke = BasicStroke(1f)
            g2.draw(
                RoundRectangle2D.Double(
                    cardX + 0.5,
                    cardY + 0.5,
                    (cardW - 1.0).coerceAtLeast(1.0),
                    (cardH - 1.0).coerceAtLeast(1.0),
                    cardRadius * 2,
                    cardRadius * 2,
                ),
            )
        } finally {
            g2.dispose()
        }
    }

    private fun centeredTextBaseline(top: Int, height: Int, fm: FontMetrics): Float =
        top + (height - fm.height) / 2f + fm.ascent - 0.5f

    private fun ellipsize(text: String, fm: FontMetrics, maxWidth: Int): String {
        if (fm.stringWidth(text) <= maxWidth) return text
        val ellipsis = "…"
        val ellW = fm.stringWidth(ellipsis)
        if (maxWidth <= ellW) return ellipsis
        var end = text.length
        while (end > 1 && fm.stringWidth(text.substring(0, end)) + ellW > maxWidth) {
            end--
        }
        return text.substring(0, end) + ellipsis
    }

    private fun resolveBadgePalette(
        tone: TrayBadgeTone,
        dark: Boolean,
        enabled: Boolean,
    ): Triple<Color, Color, Color?> {
        if (!enabled) {
            return Triple(
                if (dark) Color(255, 255, 255, 10) else Color(0, 0, 0, 10),
                if (dark) Color(0x63, 0x66, 0x75) else Color(0xA2, 0xA6, 0xB5),
                null,
            )
        }
        return when (tone) {
            TrayBadgeTone.NEUTRAL -> Triple(
                if (dark) Color(255, 255, 255, 16) else Color(0, 0, 0, 14),
                if (dark) Color(0xB8, 0xBC, 0xCB) else Color(0x52, 0x55, 0x63),
                if (dark) Color(255, 255, 255, 22) else Color(0, 0, 0, 18),
            )
            TrayBadgeTone.ACCENT -> Triple(
                if (dark) Color(0x0A, 0x84, 0xFF, 36) else Color(0x00, 0x7A, 0xFF, 22),
                if (dark) Color(0x64, 0xB5, 0xFF) else Color(0x00, 0x60, 0xD1),
                if (dark) Color(0x0A, 0x84, 0xFF, 70) else Color(0x00, 0x7A, 0xFF, 52),
            )
            TrayBadgeTone.RECORDING -> Triple(
                if (dark) Color(0xFF, 0x45, 0x3A, 38) else Color(0xEF, 0x44, 0x44, 22),
                if (dark) Color(0xFF, 0x7A, 0x72) else Color(0xCC, 0x22, 0x22),
                if (dark) Color(0xFF, 0x45, 0x3A, 74) else Color(0xEF, 0x44, 0x44, 54),
            )
            TrayBadgeTone.LIVE -> Triple(
                if (dark) Color(0x30, 0xD1, 0x58, 34) else Color(0x24, 0x8A, 0x3D, 22),
                if (dark) Color(0x5E, 0xE0, 0x7B) else Color(0x1B, 0x72, 0x31),
                if (dark) Color(0x30, 0xD1, 0x58, 68) else Color(0x24, 0x8A, 0x3D, 50),
            )
            TrayBadgeTone.WARNING -> Triple(
                if (dark) Color(0xFF, 0x9F, 0x0A, 36) else Color(0xD9, 0x77, 0x06, 22),
                if (dark) Color(0xFF, 0xBD, 0x4A) else Color(0xB4, 0x53, 0x09),
                if (dark) Color(0xFF, 0x9F, 0x0A, 72) else Color(0xD9, 0x77, 0x06, 52),
            )
        }
    }

    private fun blendTowardsWhite(c: Color, factor: Float): Color {
        val r = (c.red + (255 - c.red) * factor).toInt().coerceIn(0, 255)
        val g = (c.green + (255 - c.green) * factor).toInt().coerceIn(0, 255)
        val b = (c.blue + (255 - c.blue) * factor).toInt().coerceIn(0, 255)
        return Color(r, g, b)
    }

    private fun darkenColor(c: Color, factor: Float): Color {
        val r = (c.red * (1f - factor)).toInt().coerceIn(0, 255)
        val g = (c.green * (1f - factor)).toInt().coerceIn(0, 255)
        val b = (c.blue * (1f - factor)).toInt().coerceIn(0, 255)
        return Color(r, g, b)
    }

    /**
     * 自绘高 DPI 锐利矢量图标（15x15 逻辑坐标系，零字体缺字风险）。
     */
    private fun drawVectorIcon(
        g2: Graphics2D,
        icon: TrayMenuIcon,
        x: Double,
        y: Double,
        s: Double,
        color: Color,
    ) {
        val prevStroke = g2.stroke
        val prevColor = g2.color
        g2.color = color
        g2.stroke = BasicStroke(1.35f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)

        when (icon) {
            TrayMenuIcon.NONE -> Unit
            TrayMenuIcon.WINDOW -> {
                val pad = 1.4
                g2.draw(RoundRectangle2D.Double(x + pad, y + pad + 0.6, s - pad * 2, s - pad * 2 - 1.2, 3.4, 3.4))
                g2.draw(Line2D.Double(x + pad + 0.4, y + pad + 4.2, x + s - pad - 0.4, y + pad + 4.2))
            }
            TrayMenuIcon.MULTIVIEW -> {
                val gap = 2.0
                val cell = (s - 3.6 - gap) / 2.0
                val ox = x + 1.8
                val oy = y + 1.8
                g2.draw(RoundRectangle2D.Double(ox, oy, cell, cell, 2.0, 2.0))
                g2.draw(RoundRectangle2D.Double(ox + cell + gap, oy, cell, cell, 2.0, 2.0))
                g2.draw(RoundRectangle2D.Double(ox, oy + cell + gap, cell, cell, 2.0, 2.0))
                g2.draw(RoundRectangle2D.Double(ox + cell + gap, oy + cell + gap, cell, cell, 2.0, 2.0))
            }
            TrayMenuIcon.PAUSE -> {
                g2.fill(RoundRectangle2D.Double(x + 3.4, y + 2.4, 2.8, s - 4.8, 1.8, 1.8))
                g2.fill(RoundRectangle2D.Double(x + s - 6.2, y + 2.4, 2.8, s - 4.8, 1.8, 1.8))
            }
            TrayMenuIcon.PLAY -> {
                val p = Path2D.Double()
                p.moveTo(x + 4.0, y + 2.6)
                p.lineTo(x + s - 2.6, y + s / 2.0)
                p.lineTo(x + 4.0, y + s - 2.6)
                p.closePath()
                g2.fill(p)
            }
            TrayMenuIcon.REFRESH -> {
                val pad = 2.0
                val d = s - pad * 2
                g2.draw(Arc2D.Double(x + pad, y + pad, d, d, 32.0, 285.0, Arc2D.OPEN))
                val arrow = Path2D.Double()
                arrow.moveTo(x + s - 4.2, y + 1.8)
                arrow.lineTo(x + s - 1.6, y + 4.8)
                arrow.lineTo(x + s - 5.2, y + 5.2)
                g2.draw(arrow)
            }
            TrayMenuIcon.REPLAY -> {
                val pad = 2.0
                val d = s - pad * 2
                g2.draw(Arc2D.Double(x + pad, y + pad, d, d, 145.0, -285.0, Arc2D.OPEN))
                val arrow = Path2D.Double()
                arrow.moveTo(x + 2.0, y + 2.2)
                arrow.lineTo(x + 2.0, y + 5.6)
                arrow.lineTo(x + 5.4, y + 5.6)
                g2.draw(arrow)
                g2.fill(Ellipse2D.Double(x + s / 2.0 - 1.6, y + s / 2.0 - 1.6, 3.2, 3.2))
            }
            TrayMenuIcon.RECORDING_DOT -> {
                val cx = x + s / 2.0
                val cy = y + s / 2.0
                g2.color = Color(color.red, color.green, color.blue, 60)
                g2.fill(Ellipse2D.Double(cx - 5.2, cy - 5.2, 10.4, 10.4))
                g2.color = color
                g2.fill(Ellipse2D.Double(cx - 3.0, cy - 3.0, 6.0, 6.0))
            }
            TrayMenuIcon.FOLDER -> {
                val p = Path2D.Double()
                p.moveTo(x + 1.6, y + 3.2)
                p.lineTo(x + 5.6, y + 3.2)
                p.lineTo(x + 7.2, y + 4.8)
                p.lineTo(x + s - 1.6, y + 4.8)
                p.lineTo(x + s - 1.6, y + s - 2.2)
                p.lineTo(x + 1.6, y + s - 2.2)
                p.closePath()
                g2.draw(p)
            }
            TrayMenuIcon.SETTINGS -> {
                // 双行滑块设置图标：15x15 小尺寸下辨识度远高于散射齿轮
                val y1 = y + 4.5
                val y2 = y + s - 4.5
                val k1 = x + 5.2
                val k2 = x + s - 5.2
                val r = 2.0
                g2.draw(Line2D.Double(x + 1.6, y1, k1 - r, y1))
                g2.draw(Line2D.Double(k1 + r, y1, x + s - 1.6, y1))
                g2.draw(Ellipse2D.Double(k1 - r, y1 - r, r * 2.0, r * 2.0))

                g2.draw(Line2D.Double(x + 1.6, y2, k2 - r, y2))
                g2.draw(Line2D.Double(k2 + r, y2, x + s - 1.6, y2))
                g2.draw(Ellipse2D.Double(k2 - r, y2 - r, r * 2.0, r * 2.0))
            }
            TrayMenuIcon.POWER -> {
                val pad = 2.0
                val d = s - pad * 2
                g2.draw(Arc2D.Double(x + pad, y + pad + 0.6, d, d, 130.0, 280.0, Arc2D.OPEN))
                g2.draw(Line2D.Double(x + s / 2.0, y + 1.6, x + s / 2.0, y + s / 2.0))
            }
        }

        g2.stroke = prevStroke
        g2.color = prevColor
    }
}
