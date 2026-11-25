package com.liverec.desktop.ui

import com.liverec.desktop.core.AppLog
import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Font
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
import java.awt.geom.Ellipse2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BaseMultiResolutionImage
import java.awt.image.BufferedImage
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.JPanel
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import kotlin.math.ceil

internal sealed interface TrayMenuEntry {
    data class Action(
        val label: String,
        val danger: Boolean = false,
        val onClick: () -> Unit,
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
 * 彻底取代 Win32 原生 PopupMenu（中文 tofu 方块）与经典 JPopupMenu（左侧 38px 空白图标槽与生硬直角白框），
 * 对齐桌面端 Apple macOS / Windows 11 视觉语言：无左侧空白槽、支持浅/深色切换、顶部运行状态条与多分辨率图标。
 */
internal class AwtTray(
    private val iconImage: Image,
    private val tooltip: String,
    private val onActivate: () -> Unit,
) {

    @Volatile
    private var trayIcon: TrayIcon? = null

    private var statusText: String = "正在启动…"
    private var statusColor: Color = Color(0x8E, 0x8E, 0x93)
    private var isDark: Boolean = true
    private var entries: List<TrayMenuEntry> = emptyList()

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
                dismissMenu()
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
                { dismissMenu() },
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW,
            )
            addWindowFocusListener(object : WindowFocusListener {
                override fun windowGainedFocus(e: WindowEvent) {}
                override fun windowLostFocus(e: WindowEvent) {
                    dismissMenu()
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
            statusText = statusText,
            statusColor = statusColor,
            isDark = isDark,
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
        val task = Runnable {
            val tray = ensureTrayIcon() ?: return@Runnable
            tray.toolTip = tooltip
            this.statusText = statusText
            this.statusColor = statusColor
            this.isDark = isDark
            this.entries = items
            menuPanel.updateState(statusText, statusColor, isDark, items)
            if (popupDialog.isVisible) {
                popupDialog.pack()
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
                override fun mouseReleased(e: MouseEvent) {
                    if (e.isPopupTrigger || e.button == MouseEvent.BUTTON3) {
                        showMenu()
                    } else if (e.button == MouseEvent.BUTTON1) {
                        dismissMenu()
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

    private fun showMenu() {
        SwingUtilities.invokeLater {
            menuPanel.updateState(statusText, statusColor, isDark, entries)
            menuPanel.clearHover()
            popupDialog.pack()

            val anchor = MouseInfo.getPointerInfo()?.location ?: Point(0, 0)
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
            popupDialog.isVisible = true
            popupDialog.toFront()
            popupDialog.requestFocus()
        }
    }

    private fun dismissMenu() {
        if (popupDialog.isVisible) {
            popupDialog.isVisible = false
        }
        menuPanel.clearHover()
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
            dismissMenu()
            runCatching { popupDialog.dispose() }
            val tray = trayIcon ?: return@Runnable
            trayIcon = null
            runCatching { SystemTray.getSystemTray().remove(tray) }
        }
        if (SwingUtilities.isEventDispatchThread()) task.run() else SwingUtilities.invokeLater(task)
    }

    companion object {
        private const val TAG = "AwtTray"

        internal fun resolveMenuFont(size: Float): Font {
            val pt = size.toInt().coerceAtLeast(11)
            for (name in listOf("Microsoft YaHei UI", "Microsoft YaHei", "SimHei", Font.DIALOG)) {
                val f = Font(name, Font.PLAIN, pt).deriveFont(size)
                if (f.canDisplayUpTo("显示主窗口暂停监控启动监控退出程序正在录制自动调度中已暂停") == -1) {
                    return f
                }
            }
            return Font(Font.DIALOG, Font.PLAIN, pt).deriveFont(size)
        }

        fun watermelonMultiResolutionIcon(): Image {
            val images = listOf(16, 20, 24, 32, 48, 64).map { watermelonIcon(it) }
            return BaseMultiResolutionImage(*images.toTypedArray())
        }

        fun watermelonIcon(size: Int): Image {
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
            } finally {
                g.dispose()
            }
            return img
        }
    }
}

/**
 * 自绘系统托盘浮层内容面板（支持直接离屏光栅化与交互，无任何 Win32 左侧空白图标槽）。
 */
internal class TrayMenuSurfacePanel(
    private val supportsTranslucency: Boolean = true,
    private val onInvoke: (() -> Unit) -> Unit = {},
) : JPanel() {

    private data class LayoutRow(
        val rect: Rectangle,
        val entry: TrayMenuEntry,
    )

    private var statusText: String = ""
    private var statusColor: Color = Color(0x8E, 0x8E, 0x93)
    private var isDark: Boolean = true
    private var entries: List<TrayMenuEntry> = emptyList()
    private var rows: List<LayoutRow> = emptyList()
    private var hoveredIndex: Int = -1

    private val itemFont = AwtTray.resolveMenuFont(13f)
    private val statusFont = AwtTray.resolveMenuFont(11.5f)

    private val halo = if (supportsTranslucency) 8 else 0
    private val cardRadius = if (supportsTranslucency) 10.0 else 0.0
    private val headerHeight = 28
    private val actionHeight = 32
    private val sepHeight = 9
    private val outerPadV = 5
    private val cardInsetH = 12
    private val hoverInsetH = 5

    init {
        isOpaque = !supportsTranslucency
        val mouseAdapter = object : MouseAdapter() {
            override fun mouseMoved(e: MouseEvent) {
                updateHover(findActionIndex(e.point))
            }

            override fun mouseExited(e: MouseEvent) {
                updateHover(-1)
            }

            override fun mouseReleased(e: MouseEvent) {
                val idx = findActionIndex(e.point)
                val row = rows.getOrNull(idx)?.entry as? TrayMenuEntry.Action ?: return
                onInvoke(row.onClick)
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
        this.statusText = statusText
        this.statusColor = statusColor
        this.isDark = isDark
        this.entries = items
        recomputeLayout()
        revalidate()
        repaint()
    }

    fun clearHover() {
        updateHover(-1)
    }

    private fun updateHover(next: Int) {
        if (hoveredIndex == next) return
        hoveredIndex = next
        cursor = if (next >= 0) Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) else Cursor.getDefaultCursor()
        repaint()
    }

    private fun findActionIndex(p: Point): Int =
        rows.indexOfFirst { row -> row.entry is TrayMenuEntry.Action && row.rect.contains(p) }

    private fun recomputeLayout(): Dimension {
        val statusFm = getFontMetrics(statusFont)
        val itemFm = getFontMetrics(itemFont)
        val headerContentWidth = if (statusText.isNotBlank()) statusFm.stringWidth(statusText) + 14 + cardInsetH * 2 else 0
        val maxActionWidth = entries.filterIsInstance<TrayMenuEntry.Action>()
            .maxOfOrNull { itemFm.stringWidth(it.label) + cardInsetH * 2 } ?: 0
        val cardWidth = maxOf(188, headerContentWidth, maxActionWidth)

        var y = halo + outerPadV
        if (statusText.isNotBlank()) {
            y += headerHeight + 1
        }
        val built = ArrayList<LayoutRow>(entries.size)
        for (entry in entries) {
            val h = if (entry is TrayMenuEntry.Separator) sepHeight else actionHeight
            built += LayoutRow(
                rect = Rectangle(halo + hoverInsetH, y, cardWidth - hoverInsetH * 2, h),
                entry = entry,
            )
            y += h
        }
        y += outerPadV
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

            // 柔和多段阴影
            if (supportsTranslucency && halo > 0) {
                val shadowPasses = listOf(
                    3 to if (isDark) 42 else 18,
                    2 to if (isDark) 60 else 28,
                    1 to if (isDark) 78 else 38,
                )
                for ((expand, alpha) in shadowPasses) {
                    g2.color = Color(0, 0, 0, alpha)
                    val sr = cardRadius + expand
                    g2.fill(
                        RoundRectangle2D.Double(
                            cardX - expand,
                            cardY - expand + 2.0,
                            cardW + expand * 2,
                            cardH + expand * 2,
                            sr * 2,
                            sr * 2,
                        ),
                    )
                }
            }

            val cardBg = if (isDark) Color(0x24, 0x24, 0x28) else Color(0xFF, 0xFF, 0xFF)
            val cardBorder = if (isDark) Color(0x38, 0x38, 0x42) else Color(0xDC, 0xDC, 0xE4)
            val dividerColor = if (isDark) Color(0x33, 0x33, 0x3B) else Color(0xEB, 0xEB, 0xF0)
            val textPrimary = if (isDark) Color(0xF5, 0xF5, 0xF7) else Color(0x1D, 0x1D, 0x1F)
            val textSecondary = if (isDark) Color(0xA1, 0xA1, 0xA6) else Color(0x63, 0x63, 0x68)
            val hoverBg = if (isDark) Color(0x32, 0x32, 0x3A) else Color(0xEF, 0xEF, 0xF4)
            val dangerRed = Color(0xFF, 0x45, 0x3A)
            val dangerHoverBg = Color(0xFF, 0x45, 0x3A, 30)

            val cardShape = RoundRectangle2D.Double(cardX, cardY, cardW, cardH, cardRadius * 2, cardRadius * 2)
            g2.color = cardBg
            g2.fill(cardShape)

            var curY = halo + outerPadV
            if (statusText.isNotBlank()) {
                g2.color = statusColor
                val dotSize = 7.0
                val dotX = (halo + cardInsetH).toDouble()
                val dotY = curY + (headerHeight - dotSize) / 2.0
                g2.fill(Ellipse2D.Double(dotX, dotY, dotSize, dotSize))

                g2.font = statusFont
                val fm = g2.fontMetrics
                val textY = curY + (headerHeight + fm.ascent - fm.descent) / 2f
                g2.color = textSecondary
                g2.drawString(statusText, (halo + cardInsetH + 13).toFloat(), textY)

                curY += headerHeight
                g2.color = dividerColor
                g2.fillRect(halo + cardInsetH, curY, ceil(cardW).toInt() - cardInsetH * 2, 1)
            }

            rows.forEachIndexed { idx, row ->
                when (val entry = row.entry) {
                    TrayMenuEntry.Separator -> {
                        val lineY = row.rect.y + row.rect.height / 2
                        g2.color = dividerColor
                        g2.fillRect(halo + cardInsetH, lineY, ceil(cardW).toInt() - cardInsetH * 2, 1)
                    }
                    is TrayMenuEntry.Action -> {
                        if (idx == hoveredIndex) {
                            g2.color = if (entry.danger) dangerHoverBg else hoverBg
                            g2.fill(
                                RoundRectangle2D.Double(
                                    row.rect.x.toDouble(),
                                    row.rect.y.toDouble(),
                                    row.rect.width.toDouble(),
                                    row.rect.height.toDouble(),
                                    12.0,
                                    12.0,
                                ),
                            )
                        }
                        g2.font = itemFont
                        val fm = g2.fontMetrics
                        val baseY = row.rect.y + (row.rect.height + fm.ascent - fm.descent) / 2f
                        g2.color = if (entry.danger) dangerRed else textPrimary
                        g2.drawString(entry.label, (halo + cardInsetH).toFloat(), baseY)
                    }
                }
            }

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
}
