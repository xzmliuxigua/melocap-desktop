package com.liverec.desktop.ui

import com.liverec.desktop.core.AppLog
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.GraphicsEnvironment
import java.awt.Image
import java.awt.MouseInfo
import java.awt.Point
import java.awt.RenderingHints
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.Window
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import java.awt.image.BufferedImage
import javax.swing.JDialog
import javax.swing.JMenuItem
import javax.swing.JPopupMenu
import javax.swing.SwingUtilities
import javax.swing.event.PopupMenuEvent
import javax.swing.event.PopupMenuListener

/**
 * 基于 Swing JPopupMenu + 隐藏 JDialog 实现的系统托盘。
 *
 * ## 为什么不使用 AWT 原生 PopupMenu
 * Windows 上的 AWT 原生 `PopupMenu` 使用 Win32 原生菜单渲染。在现代 Windows / JDK 21 下，
 * Win32 托盘菜单的字体回退机制失效，导致中文字符显示为空白方块（tofu）。
 *
 * 本类采用经典且稳定的 Swing `JPopupMenu` 方案：
 * 1. `TrayIcon` 不绑定原生 `popupMenu`，右键点击由 `MouseListener.mouseReleased` 捕获；
 * 2. 弹出的菜单使用 Swing `JPopupMenu`，基于 Java2D 完整支持中文字体（如微软雅黑）抗锯齿渲染；
 * 3. 关联一个隐藏微型 `JDialog`（Window.Type.UTILITY）作为 invoker，结合 `WindowFocusListener`
 *    实现点击外部盲区自动关闭菜单的原生体验。
 */
internal class AwtTray(
    private val iconImage: Image,
    private val tooltip: String,
    private val onActivate: () -> Unit,
) {

    @Volatile
    private var trayIcon: TrayIcon? = null
    private val popupMenu: JPopupMenu
    private val dummyDialog: JDialog

    init {
        // LookAndFeel 应在创建 Swing 组件前由启动入口设置，这里直接构造菜单与隐形宿主窗口
        popupMenu = JPopupMenu().apply {
            addPopupMenuListener(object : PopupMenuListener {
                override fun popupMenuWillBecomeVisible(e: PopupMenuEvent) {}
                override fun popupMenuWillBecomeInvisible(e: PopupMenuEvent) {
                    dummyDialog.isVisible = false
                }
                override fun popupMenuCanceled(e: PopupMenuEvent) {
                    dummyDialog.isVisible = false
                }
            })
        }
        dummyDialog = JDialog().apply {
            isUndecorated = true
            size = Dimension(1, 1)
            type = Window.Type.UTILITY
            focusableWindowState = true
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
        val task = Runnable {
            val tray = ensureTrayIcon() ?: return@Runnable
            tray.toolTip = tooltip

            popupMenu.removeAll()
            val font = menuFont()
            for (entry in items) {
                if (entry == null) {
                    popupMenu.addSeparator()
                    continue
                }
                val (label, action) = entry
                val mi = JMenuItem(label).apply {
                    this.font = font
                    addActionListener {
                        dismissMenu()
                        action()
                    }
                }
                popupMenu.add(mi)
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
            val p = MouseInfo.getPointerInfo()?.location ?: Point(0, 0)
            dummyDialog.location = p
            dummyDialog.isVisible = true
            dummyDialog.toFront()

            val menuSize = popupMenu.preferredSize
            val screenBounds = GraphicsEnvironment.getLocalGraphicsEnvironment()
                .maximumWindowBounds

            var x = p.x
            if (x + menuSize.width > screenBounds.x + screenBounds.width) {
                x = screenBounds.x + screenBounds.width - menuSize.width
            }
            if (x < screenBounds.x) {
                x = screenBounds.x
            }

            var y = p.y - menuSize.height
            if (y < screenBounds.y) {
                y = p.y
            }
            if (y + menuSize.height > screenBounds.y + screenBounds.height) {
                y = screenBounds.y + screenBounds.height - menuSize.height
            }

            popupMenu.show(dummyDialog, x - p.x, y - p.y)
        }
    }

    private fun dismissMenu() {
        popupMenu.isVisible = false
        dummyDialog.isVisible = false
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
            runCatching { dummyDialog.dispose() }
            val tray = trayIcon ?: return@Runnable
            trayIcon = null
            runCatching { SystemTray.getSystemTray().remove(tray) }
        }
        if (SwingUtilities.isEventDispatchThread()) task.run() else SwingUtilities.invokeLater(task)
    }

    private fun menuFont(): Font {
        for (name in listOf("Microsoft YaHei UI", "Microsoft YaHei", "SimHei", "Dialog")) {
            val f = Font(name, Font.PLAIN, 12)
            if (f.canDisplayUpTo("显示主窗口暂停监控启动监控退出程序活跃录制") == -1) return f
        }
        return Font(Font.DIALOG, Font.PLAIN, 12)
    }

    companion object {
        private const val TAG = "AwtTray"

        fun watermelonIcon(size: Int): Image {
            val img = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
            val g = img.createGraphics()
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g.color = Color(0x1A, 0x1B, 0x22)
                g.fillRoundRect(0, 0, size, size, (size * 0.44).toInt(), (size * 0.44).toInt())

                val cx = size / 2
                val cy = size / 2
                fun circle(radiusRatio: Double, color: Color) {
                    val r = (size * radiusRatio).toInt()
                    g.color = color
                    g.fillOval(cx - r, cy - r, r * 2, r * 2)
                }
                circle(0.269, Color(0x20, 0xB4, 0x38))
                circle(0.236, Color(0xF2, 0xF2, 0xF5))
                circle(0.208, Color(0xFF, 0x45, 0x3A))

                g.color = Color(0x1A, 0x1B, 0x22)
                val seed = (size * 0.045).toInt().coerceAtLeast(1)
                for ((dx, dy) in listOf(-0.08 to -0.06, 0.02 to 0.06, 0.09 to -0.02)) {
                    val sx = (cx + size * dx).toInt()
                    val sy = (cy + size * dy).toInt()
                    g.fillOval(sx - seed, sy - seed * 2, seed * 2, seed * 4)
                }
            } finally {
                g.dispose()
            }
            return img
        }
    }
}
