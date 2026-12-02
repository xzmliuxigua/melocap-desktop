package com.liverec.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.window.*
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AppVersion
import com.liverec.desktop.core.RemoteUpdateInfo
import com.liverec.desktop.data.Credentials
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.postprocess.ConversionController
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.ui.MainWindow
import com.liverec.desktop.ui.NavItem
import com.liverec.desktop.ui.components.UpdateDialog
import com.liverec.desktop.ui.onNavRequested
import com.liverec.desktop.ui.player.PlaybackRequest
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileLock
import javax.swing.SwingUtilities

private const val TAG = "Main"
private const val IPC_PORT = 29876
private var lockFileChannel: RandomAccessFile? = null
private var instanceLock: FileLock? = null
private var ipcServerSocket: java.net.ServerSocket? = null
@Volatile
private var onWakeRequested: (() -> Unit)? = null
private val shutdownExecuted = java.util.concurrent.atomic.AtomicBoolean(false)

private fun bringFrameToFront(frame: java.awt.Frame) {
    runCatching {
        if (!frame.isVisible) {
            frame.isVisible = true
        }
        val state = frame.extendedState
        if ((state and java.awt.Frame.ICONIFIED) != 0) {
            frame.extendedState = state and java.awt.Frame.ICONIFIED.inv()
        }
        val prevOnTop = frame.isAlwaysOnTop
        frame.isAlwaysOnTop = true
        frame.toFront()
        frame.requestFocus()
        frame.isAlwaysOnTop = prevOnTop
    }
}

private fun finishBackendShutdown() {
    if (!shutdownExecuted.compareAndSet(false, true)) return
    AppLog.i(TAG, "正在安全退出，收尾活跃录制与监控调度…")
    // 0. 第一时间停止视频号监听并还原 Windows 系统代理，绝不因后续耗时步骤或强杀遗留代理
    runCatching { com.liverec.desktop.sniffer.ChannelsSnifferService.shutdownAndRestoreProxy() }
    runCatching {
        kotlinx.coroutines.runBlocking {
            // 1. 先停监控，阻断退场阶段继续派发新录制
            MonitorHost.shutdown()
            // 2. 抑制停录回调触发新的自动转封装
            RecordingController.beginShutdown()
            // 3. 等待活跃录制原子段尾与弹幕落盘
            RecordingController.stopAllAndJoin(4_500L)
            // 4. 取消进行中的转码、剪辑导出与快速挑段任务
            ConversionController.cancelAll()
            com.liverec.desktop.ui.player.cancelQuickClipExports()
            if (!com.liverec.desktop.editing.EditingExportController.shutdownAndJoin(5_000L)) {
                AppLog.w(TAG, "剪辑任务退出等待超时，残余临时文件将在下次启动时检查")
            }
            // 5. 关闭字幕队列并持久化状态
            com.liverec.desktop.translate.SubtitleService.shutdown()
            MonitorHost.shutdownAndFlush(2_000L)
        }
    }
    kotlinx.coroutines.runBlocking {
        runCatching { com.liverec.desktop.data.SessionMarkerStore.flushAll(3000L) }
            .onFailure { AppLog.w(TAG, "退出时保存播放标记失败：${it.message}") }
    }
    runCatching {
        SwingUtilities.invokeLater {
            com.liverec.desktop.ui.alert.LiveAlertPopupManager.dismissAll()
        }
    }
    runCatching { com.liverec.desktop.core.SleepGuard.release() }
    runCatching { ipcServerSocket?.close() }
    runCatching { instanceLock?.release() }
    runCatching { lockFileChannel?.close() }
}

/**
 * 解析 `--play <文件或会话目录>`。
 *
 * 存在的意义有两个：一是从资源管理器把文件拖进来/做「打开方式」关联时能直接开播，
 * 二是自动化验证时可以跳过点界面这一步直接进播放器。
 */
internal fun buildPlaybackRequest(args: Array<String>): PlaybackRequest? {
    val index = args.indexOf("--play")
    if (index < 0 || index + 1 >= args.size) return null
    return playbackRequestForTarget(File(args[index + 1]), "命令行播放")
}

/** 只有打开目录才建立会话上下文；打开目录中的某个文件并不等于打开整场。 */
internal fun playbackRequestForTarget(target: File, subtitle: String): PlaybackRequest? {
    if (!target.exists()) {
        AppLog.w(TAG, "命令行指定的播放目标不存在：${target.absolutePath}")
        return null
    }

    val dir = target.takeIf { it.isDirectory }
    val files = if (dir != null) {
        val best = RecordingStorage.bestVideoIn(target)
        if (best != null && best.extension.lowercase() in setOf("mp4", "mkv")) {
            listOf(best)
        } else {
            RecordingStorage.segments(target).ifEmpty { listOfNotNull(best) }
        }
    } else {
        listOf(target.absoluteFile)
    }
    if (files.isEmpty()) {
        AppLog.w(TAG, "目录里没有可播放的视频：${target.absolutePath}")
        return null
    }

    return PlaybackRequest(
        files = files,
        sessionDir = dir,
        title = if (dir != null) target.name else target.nameWithoutExtension,
        subtitle = subtitle,
    )
}

fun main(args: Array<String>) {
    // Compose Desktop 默认走 Skia 的软件光栅化，1280×720 一帧要 40ms 以上，
    // 30fps 根本喂不动（实测每帧超时 12ms，累积下来一分钟落后三秒）。
    // 视频回放必须用 GPU 光栅化，DIRECT3D 在 Windows 上是 Skiko 的首选后端。
    // 显式指定了就不覆盖，方便出问题时用 -Dskiko.renderApi=SOFTWARE 回退排查。
    if (System.getProperty("skiko.renderApi").isNullOrBlank()) {
        System.setProperty("skiko.renderApi", "DIRECT3D")
    }

    // 日志先落盘再干别的：下面任何一步都可能崩，而崩了之后没有文件就查不到现场。
    // 和 MonitorStore 的配置放在同一个 `~/.liverec/` 下，用户找日志时不用猜地方
    runCatching {
        val home = System.getProperty("user.home") ?: "."
        AppLog.attachFile(File(home, ".liverec/liverec.log"))
    }

    // 兜底：任何未捕获异常都进日志，别让窗口凭空消失却查不到原因
    AppLog.installCrashHandler()

    // 1. 单实例互斥锁检测
    if (!acquireSingleInstanceLock()) {
        System.err.println("西瓜录制 MeloCap 已在运行中，请勿重复启动。")
        return
    }

    // 若上次在开启视频号监听期间异常崩溃，启动阶段立刻恢复 Windows 系统代理
    com.liverec.desktop.sniffer.ChannelsSnifferService.recoverProxyOnStartup()

    // 命令行直接播放入口：--play <文件或会话目录>
    val startupPlayback = buildPlaybackRequest(args)

    // 2. 核心后端与凭据存储初始化
    AppLog.i(TAG, "西瓜录制 MeloCap ${AppVersion.display} 正在启动…")
    Credentials.init()
    com.liverec.desktop.translate.SubtitleKeys.init()
    com.liverec.desktop.translate.SubtitleGlossary.init()
    MonitorHost.init()
    com.liverec.desktop.translate.SubtitleKeys.migrateFromLegacyConfig(MonitorHost.config.value)
    com.liverec.desktop.translate.SubtitleGlossary.migrateLegacyPromptIfEmpty(MonitorHost.config.value.subtitleModel.glossaryPrompt)

    // 3. 扫描并自动救回崩溃残留分段 + 清理剪辑临时残骸
    val recovered = RecordingStorage.recoverOrphans()
    if (recovered > 0) {
        AppLog.i(TAG, "启动自检：已恢复 $recovered 个上次异常崩溃残留的分段文件")
    }
    Thread({
        val recRoot = RecordingStorage.root()
        com.liverec.desktop.editing.FilmExporter.sweepFilms(
            com.liverec.desktop.editing.EditingStorage.filmsRoot(recRoot),
            com.liverec.desktop.editing.EditingExportController::isOutputBusy,
        )
        com.liverec.desktop.editing.FilmExporter.sweepFilms(
            com.liverec.desktop.export.ExportLibrary.root(recRoot),
            com.liverec.desktop.editing.EditingExportController::isOutputBusy,
        )
        com.liverec.desktop.editing.sweepCopies(
            com.liverec.desktop.editing.EditingStorage.projectsRoot(recRoot),
        )
    }, "liverec-startup-sweep").apply {
        isDaemon = true
        start()
    }

    // 4. 注册 JVM 退出钩子保证分段原子收尾
    Runtime.getRuntime().addShutdownHook(Thread {
        finishBackendShutdown()
    })

    // 4.5 先应用系统 LookAndFeel 再统一覆写带中文字形的 UIManager 字体，
    // 否则后续创建 Swing 托盘菜单后再调 setLookAndFeel 会把这里设的字体刷掉。
    runCatching {
        javax.swing.UIManager.setLookAndFeel(javax.swing.UIManager.getSystemLookAndFeelClassName())
        val uiFont = javax.swing.UIManager.getFont("MenuItem.font")
            ?: java.awt.Font("Microsoft YaHei UI", java.awt.Font.PLAIN, 12)
        val cjkFont = java.awt.Font("Microsoft YaHei UI", uiFont.style, uiFont.size)
        for (key in listOf(
            "MenuItem.font",
            "Menu.font",
            "PopupMenu.font",
            "CheckBoxMenuItem.font",
            "RadioButtonMenuItem.font",
            "Label.font",
            "ToolTip.font",
        )) {
            javax.swing.UIManager.put(key, cjkFont)
        }
        AppLog.i(TAG, "AWT 菜单字体已设为 ${cjkFont.family} ${cjkFont.size}")
    }.onFailure {
        AppLog.w(TAG, "设置 AWT 菜单字体失败：${it.message}")
    }

    // 5. 启动 Compose Desktop 应用程序
    application {
        var isOpen by remember { mutableStateOf(true) }
        var bringToFrontNonce by remember { mutableStateOf(0) }
        var mainWindowRef by remember { mutableStateOf<java.awt.Frame?>(null) }
        // 尺寸单位是 dp，Compose 会按系统 DPI 自动换算物理像素。
        // AGENTS.md 要求最小 980x640 dp；本机 150% 缩放下即 1470x960 px，屏幕 1707x1067 能放下。
        val windowState = rememberWindowState(
            width = androidx.compose.ui.unit.Dp(1160f),
            height = androidx.compose.ui.unit.Dp(720f),
            position = WindowPosition.Aligned(androidx.compose.ui.Alignment.Center),
        )
        val activateMainWindow: () -> Unit = {
            isOpen = true
            windowState.isMinimized = false
            bringToFrontNonce++
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            mainWindowRef?.let(::bringFrameToFront)
        }

        val config by MonitorHost.config.collectAsState()
        val isMonitoring by MonitorHost.running.collectAsState()
        val sessions by RecordingController.sessions.collectAsState()

        val appIconPainter = remember { createAppIconPainter() }
        // 托盘提前创建：开播通知回调（下面的 LaunchedEffect）要用它发气泡。
        val awtTray = remember { com.liverec.desktop.ui.AwtTray(
            com.liverec.desktop.ui.AwtTray.watermelonMultiResolutionIcon(),
            "西瓜录制 MeloCap",
            onActivate = activateMainWindow,
        ) }
        var pendingUpdateInfo by remember { mutableStateOf<com.liverec.desktop.core.RemoteUpdateInfo?>(null) }

        // 注册多进程单实例唤醒回调：当用户再次双击快捷方式或 bat 时，立即唤醒窗口至最前
        LaunchedEffect(Unit) {
            onWakeRequested = activateMainWindow
        }

        // 启动静默检查更新。延迟 5 秒：启动那一瞬间正在建窗口、恢复录制段、
        // 拉监控循环，抢在这时发网络请求只会让启动更慢。失败静默忽略（断网不该弹框）。
        LaunchedEffect(Unit) {
            kotlinx.coroutines.delay(5_000)
            val result = runCatching {
                com.liverec.desktop.core.UpdateChecker()
                    .checkForUpdate(currentVersionCode = AppVersion.CODE)
            }.getOrNull()
            if (result is com.liverec.desktop.core.UpdateCheckResult.HasUpdate) {
                val seen = MonitorHost.store.lastNotifiedUpdateCode.value
                if (result.info.forceUpdate || result.info.versionCode > seen) {
                    if (!result.info.forceUpdate) {
                        MonitorHost.store.markUpdateNotified(result.info.versionCode)
                    }
                    pendingUpdateInfo = result.info
                }
            }
        }

        // 挂载开播桌面气泡通知
        LaunchedEffect(Unit) {
            MonitorHost.onLiveDetected = { streamer ->
                if (MonitorHost.store.config.value.desktopNotificationOnLive) {
                    val title = "【开播通知】${streamer.displayName.ifBlank { streamer.roomId }}"
                    val desc = if (streamer.autoRecord) "已触发自动开录流…" else "开播中，未设置自动录制"
                    awtTray.notify(title, desc)
                }
            }

            // 这些房间已经不该再挂着开播通知了：清掉「用户已点 ×」的场次记账。
            // 否则抖音/虎牙/斗鱼/快手（开播时间恒为 0）点过一次就永不再提醒，
            // B 站每场新增的键也会一直堆着。
            MonitorHost.onAlertsSettled = { streamerIds ->
                com.liverec.desktop.ui.alert.LiveAlertPopupManager.forgetDismissals(streamerIds)
            }

            // 只监控房间的开播提醒。与上面分开：那个只在真正发起录制时触发，
            // 而只监控的房间永远不会走到那一步。去重与撤销由 MonitorHost 里的 liveAlerts 记账。
            MonitorHost.onWatchOnlyLive = { streamer ->
                // 1. 在所有屏幕的右下方同时弹出悬浮卡片
                com.liverec.desktop.ui.alert.LiveAlertPopupManager.showAlertOnAllScreens(streamer)

                // 2. Windows 系统托盘气泡通知
                if (MonitorHost.store.config.value.desktopNotificationOnLive) {
                    awtTray.notify("【开播提醒】${streamer.label}", "正在直播中！当前设为仅检测提醒，未自动录制")
                }
            }
        }

        LaunchedEffect(sessions.size, isMonitoring, config.themeMode) {
            val trayStatusText = when {
                sessions.isNotEmpty() -> "正在录制 · ${sessions.size} 路"
                isMonitoring -> "自动调度中 · 待机"
                else -> "调度已暂停"
            }
            val trayStatusColor = when {
                sessions.isNotEmpty() -> java.awt.Color(0xFF, 0x45, 0x3A)
                isMonitoring -> java.awt.Color(0x24, 0x8A, 0x3D)
                else -> java.awt.Color(0x8E, 0x8E, 0x93)
            }
            awtTray.update(
                tooltip = "西瓜录制 MeloCap" + if (sessions.isNotEmpty()) " (${sessions.size} 路录制中)" else "",
                statusText = trayStatusText,
                statusColor = trayStatusColor,
                isDark = config.themeMode != "light",
                items = listOf(
                    com.liverec.desktop.ui.TrayMenuEntry.Action("显示主窗口", onClick = activateMainWindow),
                    com.liverec.desktop.ui.TrayMenuEntry.Action(
                        if (isMonitoring) "暂停监控" else "启动监控",
                        onClick = { if (isMonitoring) MonitorHost.stop() else MonitorHost.start() },
                    ),
                    com.liverec.desktop.ui.TrayMenuEntry.Separator,
                    com.liverec.desktop.ui.TrayMenuEntry.Action(
                        "退出程序",
                        danger = true,
                        onClick = {
                            isOpen = false
                            awtTray.remove()
                            kotlin.concurrent.thread(isDaemon = true, name = "LiveRec-Exit") {
                                finishBackendShutdown()
                                exitApplication()
                            }
                        },
                    ),
                ),
            )
        }

        DisposableEffect(Unit) {
            onDispose { awtTray.remove() }
        }

        val closeWindowAction: () -> Unit = {
            AppLog.i(TAG, "收到窗口关闭请求（minimizeToTrayOnClose=${config.minimizeToTrayOnClose}）")
            if (config.minimizeToTrayOnClose) {
                com.liverec.desktop.sniffer.ChannelsSnifferService.stopListening()
                isOpen = false
            } else {
                isOpen = false
                awtTray.remove()
                kotlin.concurrent.thread(isDaemon = true, name = "LiveRec-Exit") {
                    finishBackendShutdown()
                    exitApplication()
                }
            }
        }

        Window(
            visible = isOpen,
            onCloseRequest = closeWindowAction,
            state = windowState,
            undecorated = true,
            title = "西瓜录制 - MeloCap",
            icon = appIconPainter,
        ) {
            DisposableEffect(window) {
                mainWindowRef = window
                onDispose { if (mainWindowRef === window) mainWindowRef = null }
            }
            // ⚠️ AWT 的尺寸**就是用户空间单位**（在这台 150% 的机器上等价于 dp），
            // 不是物理像素。`setSize(1040, 760)` 之后 `getSize()` 读回来仍是
            // `1040x760`，而 `graphicsConfiguration.bounds` 才是物理的 `1707x1067`。
            //
            // 之前这里乘了 dpiScale，于是「最小尺寸」变成 1470x960 dp ——
            // 换算成物理像素是 2205x1440，**比整块屏幕还大**。表现是用户每次想把
            // 窗口拖小一点，AWT 就把它顶回这个尺寸（"拉伸完又回去了"），
            // 而且窗口一启动就超出屏幕。
            //
            // 只设一次，不放在组合体里：这个赋值会触发 AWT 重新校验布局，
            // 每次重组都跑一遍就是拉伸时的闪烁来源。
            LaunchedEffect(Unit) {
                window.minimumSize = java.awt.Dimension(980, 640)
            }
            val isDarkTheme = config.themeMode != "light"
            var appliedWindowThemeOnce by remember { mutableStateOf(false) }
            LaunchedEffect(isOpen, isDarkTheme) {
                if (isOpen) {
                    // 首次启动立刻同步 DWM；运行时切主题延迟到扩散动效收尾后再调 dwmapi，避免 DWM 同步 IPC 抢占首帧
                    if (appliedWindowThemeOnce) {
                        kotlinx.coroutines.delay(com.liverec.desktop.ui.components.AppMotion.ThemeRevealDurationMs.toLong() + 60L)
                    }
                    appliedWindowThemeOnce = true
                    val caption = if (isDarkTheme) {
                        com.liverec.desktop.ui.theme.DarkAppColors.sidebarBackground
                    } else {
                        com.liverec.desktop.ui.theme.LightAppColors.sidebarBackground
                    }
                    com.liverec.desktop.ui.WindowsWindowTheme.apply(window, isDarkTheme, caption)
                }
            }
            LaunchedEffect(isOpen, bringToFrontNonce) {
                if (isOpen) {
                    bringFrameToFront(window)
                }
            }
            MainWindow(
                windowState = windowState,
                initialPlayback = startupPlayback,
                windowScope = this,
                onCloseWindow = closeWindowAction,
            )

            if (isOpen) {
                StartupUpdateDialog(
                    updateInfo = pendingUpdateInfo,
                    themeMode = config.themeMode,
                    onDismiss = { pendingUpdateInfo = null },
                )
            }
        }
    }
}

@Composable
internal fun StartupUpdateDialog(updateInfo: RemoteUpdateInfo?, themeMode: String, onDismiss: () -> Unit) {
    if (updateInfo == null) return
    // The startup notice is a sibling of MainWindow, not inside its theme.
    LiveRecDesktopTheme(isDark = themeMode != "light") {
        UpdateDialog(updateInfo, onDismiss)
    }
}

/**
 * 本地回环 IPC 服务端：主进程监听唤醒指令
 */
private fun startIpcServer() {
    Thread({
        try {
            val server = java.net.ServerSocket(IPC_PORT, 1, java.net.InetAddress.getByName("127.0.0.1"))
            ipcServerSocket = server
            while (!server.isClosed) {
                try {
                    val client = server.accept()
                    client.use { s ->
                        s.soTimeout = 2_000
                        val reader = s.getInputStream().bufferedReader()
                        val line = reader.readLine()
                        when {
                            line == null -> Unit
                            line.startsWith("WAKE") -> {
                                AppLog.i(TAG, "收到单实例唤醒请求，恢复主窗口")
                                SwingUtilities.invokeLater { onWakeRequested?.invoke() }
                                s.getOutputStream().write("OK WAKE\n".toByteArray())
                            }
                            line.startsWith("CHECK_ALL") -> {
                                MonitorHost.streamers.value.forEach { MonitorHost.checkNow(it.id) }
                                s.getOutputStream().write("OK CHECK_ALL\n".toByteArray())
                            }
                            line.startsWith("NAV ") -> {
                                val tabName = line.removePrefix("NAV ").trim()
                                val item = when {
                                    tabName.equals("DASHBOARD", ignoreCase = true) -> NavItem.MONITOR
                                    else -> NavItem.entries.firstOrNull { it.name.equals(tabName, ignoreCase = true) }
                                }
                                if (item != null) {
                                    SwingUtilities.invokeLater { onNavRequested?.invoke(item) }
                                    s.getOutputStream().write("OK NAV $tabName\n".toByteArray())
                                } else {
                                    s.getOutputStream().write("ERR Unknown tab $tabName\n".toByteArray())
                                }
                            }
                            line.startsWith("START_RECORD ") -> {
                                val parts = line.removePrefix("START_RECORD ")
                                    .trim()
                                    .split(Regex("\\s+"))
                                    .filter { it.isNotBlank() }
                                val platArg = parts.getOrNull(0).orEmpty()
                                val plat = PlatformId.entries.firstOrNull {
                                    it.name.equals(platArg, ignoreCase = true) ||
                                        it.key.equals(platArg, ignoreCase = true)
                                } ?: PlatformId.BILIBILI
                                val room = parts.getOrNull(1)
                                if (room.isNullOrBlank()) {
                                    s.getOutputStream().write("ERR Missing roomId\n".toByteArray())
                                } else {
                                    RecordingController.start(
                                        platform = plat,
                                        roomInput = room,
                                        key = "${plat.key}:$room",
                                    )
                                    s.getOutputStream().write("OK START_RECORD ${plat.key} $room\n".toByteArray())
                                }
                            }
                            line.startsWith("STOP_ALL") -> {
                                RecordingController.stopAll()
                                s.getOutputStream().write("OK STOP_ALL\n".toByteArray())
                            }
                            else -> s.getOutputStream().write("OK\n".toByteArray())
                        }
                        s.getOutputStream().flush()
                    }
                } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
    }, "SingleInstanceIpcServer").apply {
        isDaemon = true
        start()
    }
}

/**
 * 向正在运行的主实例发送唤醒指令
 */
private fun sendWakeSignal(): Boolean {
    return try {
        java.net.Socket("127.0.0.1", IPC_PORT).use { s ->
            s.soTimeout = 2000
            s.getOutputStream().write("WAKE\n".toByteArray())
            s.getOutputStream().flush()
            val reader = s.getInputStream().bufferedReader()
            val response = reader.readLine()
            response?.startsWith("OK") == true
        }
    } catch (_: Exception) {
        false
    }
}

/**
 * 跨进程单实例互斥文件锁与多开唤醒。
 */
private fun acquireSingleInstanceLock(): Boolean {
    var raf: RandomAccessFile? = null
    return try {
        val userHome = System.getProperty("user.home") ?: "."
        val dir = File(userHome, ".liverec").apply { mkdirs() }
        val lockFile = File(dir, "app.lock")
        raf = RandomAccessFile(lockFile, "rw")
        val lock = raf.channel.tryLock()
        if (lock != null) {
            lockFileChannel = raf
            instanceLock = lock
            startIpcServer()
            true
        } else {
            runCatching { raf.close() }
            // 尝试唤醒已在后台驻留运行的实例
            val woke = sendWakeSignal()
            if (woke) {
                System.out.println("检测到西瓜录制已在运行中，已成功唤醒主窗口至前台。")
            } else {
                System.err.println("西瓜录制 MeloCap 进程已在运行，请检查系统托盘或任务管理器。")
            }
            false
        }
    } catch (_: Exception) {
        runCatching { raf?.close() }
        // 如果文件锁系统受限，放行作为独立实例启动
        true
    }
}

/**
 * 西瓜录制官方应用图标（与手机版 ic_launcher_foreground.xml 100% 对齐）。
 */
private fun createAppIconPainter(): androidx.compose.ui.graphics.painter.Painter =
    com.liverec.desktop.ui.components.WatermelonIcon.asPainter()
