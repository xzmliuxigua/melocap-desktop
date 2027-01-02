package com.liverec.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.window.*
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.core.AppVersion
import com.liverec.desktop.core.DesktopUtils
import com.liverec.desktop.core.GlobalHotkeyManager
import com.liverec.desktop.core.HotkeyBinding
import com.liverec.desktop.core.HotkeyStatus
import com.liverec.desktop.core.RemoteUpdateInfo
import com.liverec.desktop.data.Credentials
import com.liverec.desktop.data.DANMAKU_INHERIT
import com.liverec.desktop.data.LiveTriggerMode
import com.liverec.desktop.data.ReplayHotkeyAction
import com.liverec.desktop.data.SEGMENT_INHERIT
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.monitor.MonitorPhase
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.postprocess.ConversionController
import com.liverec.desktop.recorder.Phase
import com.liverec.desktop.recorder.RecordingController
import com.liverec.desktop.recorder.RecordingStorage
import com.liverec.desktop.recorder.RoomOverrides
import com.liverec.desktop.replay.ReplayController
import com.liverec.desktop.replay.ReplayPhase
import com.liverec.desktop.replay.ReplaySaveEvent
import com.liverec.desktop.replay.ReplayStorage
import com.liverec.desktop.replay.selectHotkeyTarget
import com.liverec.desktop.ui.AwtTray
import com.liverec.desktop.ui.Format
import com.liverec.desktop.ui.MainWindow
import com.liverec.desktop.ui.NavItem
import com.liverec.desktop.ui.ShowcaseWorkspace
import com.liverec.desktop.ui.TrayBadgeTone
import com.liverec.desktop.ui.TrayHeaderInfo
import com.liverec.desktop.ui.TrayIconBadge
import com.liverec.desktop.ui.TrayMenuEntry
import com.liverec.desktop.ui.TrayMenuIcon
import com.liverec.desktop.ui.alert.LiveAlertPopupManager
import com.liverec.desktop.ui.components.UpdateDialog
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.onNavRequested
import com.liverec.desktop.ui.player.PlaybackRequest
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import com.liverec.desktop.ui.theme.StatusColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileLock
import javax.swing.SwingUtilities

private const val TAG = "Main"
private const val IPC_PORT = 29876
private const val SHOWCASE_IPC_PORT = 29877

private fun ipcPort(): Int = if (ShowcaseWorkspace.enabled) SHOWCASE_IPC_PORT else IPC_PORT

private data class TrayReplaySummary(
    val targets: List<Pair<String, String>>,
    val isForwardCapture: Boolean,
    val targetCapturing: Boolean,
)

private data class TrayRecordingEntry(
    val key: String,
    val label: String,
)

private data class TrayMonitorCounts(
    val totalStreamers: Int,
    val liveStreamers: Int,
)

private data class TrayUiFlags(
    val isDark: Boolean,
    val language: AppLanguage,
    val windowVisible: Boolean,
    val multiViewPoppedOut: Boolean,
    val multiViewPipMode: Boolean = false,
    val multiViewPipClickThrough: Boolean = false,
    val editorPoppedOut: Boolean = false,
)

private data class TraySnapshot(
    val activeRecordings: List<TrayRecordingEntry>,
    val replay: TrayReplaySummary,
    val monitorCounts: TrayMonitorCounts,
    val hotkeyStatus: HotkeyStatus,
    val isMonitoring: Boolean,
    val ui: TrayUiFlags,
    val detachableCount: Int,
    val headlessEligibleCount: Int,
)
private var lockFileChannel: RandomAccessFile? = null
private var instanceLock: FileLock? = null
private var ipcServerSocket: java.net.ServerSocket? = null
@Volatile
private var onWakeRequested: (() -> Unit)? = null
private val shutdownExecuted = java.util.concurrent.atomic.AtomicBoolean(false)
private val detachExitRequested = java.util.concurrent.atomic.AtomicBoolean(false)

private fun logWindowSkikoRenderInfo(root: java.awt.Container): Boolean {
    fun findSkiaLayer(c: java.awt.Container): org.jetbrains.skiko.SkiaLayer? {
        for (child in c.components) {
            if (child is org.jetbrains.skiko.SkiaLayer) return child
            if (child is java.awt.Container) {
                findSkiaLayer(child)?.let { return it }
            }
        }
        return null
    }
    return runCatching {
        val layer = findSkiaLayer(root) ?: return false
        val raw = layer.renderInfo
        if (raw.contains("isn't initialized", ignoreCase = true)) return false
        val summary = raw
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" | ")
        if (summary.isNotEmpty()) {
            AppLog.i(TAG, "Skiko 图形渲染器就绪：$summary")
            true
        } else {
            false
        }
    }.getOrDefault(false)
}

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

private fun finishBackendShutdown(hotkeyManager: GlobalHotkeyManager) {
    if (!shutdownExecuted.compareAndSet(false, true)) return
    AppLog.i(TAG, "正在安全退出，收尾录制、即时回放与监控调度…")
    // 第一时间停止视频号监听并还原 Windows 系统代理，避免后续收尾遗留代理。
    runCatching { com.liverec.desktop.sniffer.ChannelsSnifferService.shutdownAndRestoreProxy() }
        .onFailure { AppLog.w(TAG, "退出时还原系统代理失败：${it.message}", it) }
    runCatching { com.liverec.desktop.platform.BrowserCookieLoginClient.shutdownAll() }
        .onFailure { AppLog.w(TAG, "退出时关闭独立登录窗口失败：${it.message}", it) }
    runCatching { hotkeyManager.close() }
        .onFailure { AppLog.w(TAG, "关闭全局快捷键失败：${it.message}", it) }
    runCatching {
        kotlinx.coroutines.runBlocking {
            // 先阻止新任务：若为「退出界面转后台挂机」，必须先置位 detachShuttingDown，阻止 MonitorHost.shutdown() 误杀已移交会话！
            ReplayController.beginShutdown()
            val detachRequested = detachExitRequested.get()
            val hasActiveDetached = if (detachRequested) {
                RecordingController.beginDetachShutdown()
            } else {
                RecordingController.beginShutdown()
                false
            }
            com.liverec.desktop.upload.BilibiliUploadController.beginShutdown()
            MonitorHost.shutdown()
            val handedOffMonitor = if (detachRequested) {
                runCatching {
                    val cfg = MonitorHost.currentConfigOrNull()
                    val list = runCatching { MonitorHost.streamers.value }.getOrDefault(emptyList())
                    if (cfg != null) {
                        RecordingController.handoffHeadlessMonitorIfEligible(list, cfg)
                    } else {
                        false
                    }
                }.getOrDefault(false)
            } else {
                false
            }
            val detachMode = detachRequested && (hasActiveDetached || handedOffMonitor)

            // 并行等待录制段尾落盘与回放缓冲收尾。
            val replayShutdown = launch(Dispatchers.IO) {
                runCatching {
                    ReplayController.stopAllAndJoin(timeoutMillis = 5_000L)
                    val exportsFinished = withTimeoutOrNull(2_000L) {
                        while (ReplayController.hasActiveExports) kotlinx.coroutines.delay(50L)
                        true
                    } ?: false
                    if (exportsFinished) {
                        ReplayStorage.cleanupStaleBuffers(activeDirs = ReplayController.activeBufferDirs())
                    } else {
                        // trackedActiveDirs 会保护正在使用的导出工作目录，留待下次启动清理。
                        AppLog.w(TAG, "仍有即时回放正在保存，临时目录留待下次启动清理")
                    }
                }.onFailure { AppLog.w(TAG, "收尾即时回放失败：${it.message}", it) }
            }
            if (detachMode) {
                com.liverec.desktop.recorder.DaemonRuntime.requestDetachOnExit(true)
                val langCode = runCatching { MonitorHost.currentConfigOrNull()?.appLanguage }.getOrNull()
                val shown = runCatching {
                    com.liverec.desktop.recorder.DaemonRuntime.showDaemonTray(language = langCode)
                }.onFailure { AppLog.w(TAG, "切换轻后台常驻托盘失败：${it.message}") }.getOrDefault(false)
                if (!shown) {
                    AppLog.w(TAG, "切换轻后台常驻托盘未成功（可能是旧版后台或通信超时）")
                }
                RecordingController.stopNonDetachableAndJoin(4_500L)
                RecordingController.joinActiveJobs(4_500L)
            } else {
                RecordingController.stopAllAndJoin(4_500L)
            }
            replayShutdown.join()

            // 取消进行中的转码、投稿、剪辑导出与快速挑段任务。
            ConversionController.cancelAll()
            com.liverec.desktop.upload.BilibiliUploadController.cancelAll()
            com.liverec.desktop.ui.player.cancelQuickClipExports()
            if (!com.liverec.desktop.editing.EditingExportController.shutdownAndJoin(5_000L)) {
                AppLog.w(TAG, "剪辑任务退出等待超时，残余临时文件将在下次启动时检查")
            }
            // 等待进行中的剪辑草稿与字幕保存落盘，避免退出截断。
            com.liverec.desktop.ui.screens.MediaScreenCache.awaitAllPendingProjectSaves(2_000L)
            // 关闭字幕队列并持久化状态。
            com.liverec.desktop.translate.SubtitleService.shutdown()
            MonitorHost.shutdownAndFlush(2_000L)
        }
    }.onFailure { AppLog.w(TAG, "退出收尾失败：${it.message}", it) }
    kotlinx.coroutines.runBlocking {
        runCatching { com.liverec.desktop.data.SessionMarkerStore.flushAll(3000L) }
            .onFailure { AppLog.w(TAG, "退出时保存播放标记失败：${it.message}", it) }
    }
    runCatching {
        SwingUtilities.invokeLater { LiveAlertPopupManager.dismissAll() }
    }
    runCatching { com.liverec.desktop.multiview.MultiViewController.shutdownAndAwait(2_000L) }
        .onFailure { AppLog.w(TAG, "等待监控室解码进程清理超时或失败：${it.message}", it) }
    runCatching { com.liverec.desktop.recorder.LiveFlvRelayHub.shutdown() }
    runCatching { com.liverec.desktop.recorder.DaemonRuntime.shutdownIfNotDetached() }
    runCatching { com.liverec.desktop.danmaku.LiveDanmakuHub.shutdown() }
    runCatching { com.liverec.desktop.player.PlaybackController.awaitPendingCleanups(2_000L) }
        .onFailure { AppLog.w(TAG, "等待播放器子进程清理超时或失败：${it.message}", it) }
    runCatching { com.liverec.desktop.core.WindowsTimerPrecision.shutdown() }
    runCatching { com.liverec.desktop.core.SleepGuard.release() }
    runCatching { ipcServerSocket?.close() }
    runCatching { instanceLock?.release() }
    runCatching { lockFileChannel?.close() }
    runCatching { AppLog.flush() }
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

internal fun resolveStartupSkikoRenderApi(uiRenderApi: String?): String =
    when (com.liverec.desktop.data.MonitorConfig.sanitizeUiRenderApi(uiRenderApi)) {
        com.liverec.desktop.data.MonitorConfig.UI_RENDER_API_OPENGL -> "OPENGL"
        com.liverec.desktop.data.MonitorConfig.UI_RENDER_API_SOFTWARE -> "SOFTWARE"
        else -> "DIRECT3D"
    }

internal fun readConfiguredUiRenderApi(
    file: File = com.liverec.desktop.data.MonitorStore.defaultFile(),
): String {
    if (!file.isFile) return com.liverec.desktop.data.MonitorConfig.UI_RENDER_API_AUTO
    return try {
        val root = org.json.JSONObject(file.readText(Charsets.UTF_8))
        com.liverec.desktop.data.MonitorConfig.sanitizeUiRenderApi(
            root.optJSONObject("config")?.optString("uiRenderApi"),
        )
    } catch (_: Exception) {
        com.liverec.desktop.data.MonitorConfig.UI_RENDER_API_AUTO
    }
}

fun main(args: Array<String>) {
    // 剪辑无界面 CLI / MCP 与独立剪辑窗口入口：必须在单实例锁与 MonitorHost 初始化之前分流
    if ("--editor-cli" in args) {
        val forwarded = args.filterNot { it == "--editor-cli" }.toTypedArray()
        kotlin.system.exitProcess(com.liverec.desktop.editing.EditorCli.run(forwarded))
    }
    if ("--editor-mcp" in args) {
        val forwarded = arrayOf("mcp") + args.filterNot { it == "--editor-mcp" }.toTypedArray()
        kotlin.system.exitProcess(com.liverec.desktop.editing.EditorCli.run(forwarded))
    }
    if ("--editor" in args) {
        if (System.getProperty("skiko.renderApi").isNullOrBlank()) {
            System.setProperty("skiko.renderApi", resolveStartupSkikoRenderApi(readConfiguredUiRenderApi()))
        }
        if (System.getProperty("sun.awt.noerasebackground").isNullOrBlank()) {
            System.setProperty("sun.awt.noerasebackground", "true")
        }
        com.liverec.desktop.ui.screens.launchStandaloneEditor(
            com.liverec.desktop.ui.screens.parseStandaloneEditorArgs(args),
        )
        return
    }
    val compareUi = "--compare-ui" in args && !ShowcaseWorkspace.enabled
    val minimizedArg = com.liverec.desktop.core.WindowsAutoStart.hasMinimizedArg(args)
    val windowTitle = when {
        compareUi -> "西瓜录制 MeloCap · 新版对比"
        ShowcaseWorkspace.enabled -> "MeloCap · UI 体验预览"
        else -> "西瓜录制 - MeloCap"
    }
    // Compose Desktop 默认走 Skia 的软件光栅化，1280×720 一帧要 40ms 以上，
    // 30fps 根本喂不动（实测每帧超时 12ms，累积下来一分钟落后三秒）。
    // 视频回放必须用 GPU 光栅化，DIRECT3D 在 Windows 上是 Skiko 的首选后端。
    // 显式指定了就不覆盖，方便出问题时用 -Dskiko.renderApi=SOFTWARE 回退排查。
    if (System.getProperty("skiko.renderApi").isNullOrBlank()) {
        System.setProperty("skiko.renderApi", resolveStartupSkikoRenderApi(readConfiguredUiRenderApi()))
    }
    // 禁用 Windows AWT 原生 GDI 背景擦除（WM_ERASEBKGND），消除窗口拉伸时的白/灰底闪烁。
    if (System.getProperty("sun.awt.noerasebackground").isNullOrBlank()) {
        System.setProperty("sun.awt.noerasebackground", "true")
    }

    // 日志先落盘再干别的：下面任何一步都可能崩，而崩了之后没有文件就查不到现场。
    // 和 MonitorStore 的配置放在同一个 `~/.liverec/` 下，用户找日志时不用猜地方
    runCatching {
        val home = System.getProperty("user.home") ?: "."
        AppLog.attachFile(File(home, ".liverec/liverec.log"))
    }

    // 兜底：任何未捕获异常都进日志，别让窗口凭空消失却查不到原因
    AppLog.installCrashHandler()

    // 1. 单实例互斥锁检测（开机静默启动遇已有实例时直接静默退出，不弹窗打扰）
    if (!acquireSingleInstanceLock(wakeExisting = !minimizedArg)) {
        System.err.println("西瓜录制 MeloCap 已在运行中，请勿重复启动。")
        return
    }

    // 若上次在开启视频号监听期间异常崩溃，启动阶段立刻恢复 Windows 系统代理
    if (!ShowcaseWorkspace.enabled) {
        com.liverec.desktop.sniffer.ChannelsSnifferService.recoverProxyOnStartup()
    }

    // 命令行直接播放入口：--play <文件或会话目录>
    val startupPlayback = buildPlaybackRequest(args)
    val startMinimized = minimizedArg &&
        startupPlayback == null &&
        !compareUi &&
        !ShowcaseWorkspace.enabled &&
        runCatching { java.awt.SystemTray.isSupported() }.getOrDefault(false)

    // 2. 核心后端与凭据存储初始化
    AppLog.i(TAG, "西瓜录制 MeloCap ${AppVersion.display} 正在启动…")
    Credentials.init()
    com.liverec.desktop.translate.SubtitleKeys.init()
    com.liverec.desktop.translate.SubtitleGlossary.init()
    // 重开恢复顺序铁律：先探测 daemon.json 并恢复活跃录制会话 + 解除后台盯开播/清 Cookie，再初始化 MonitorHost！
    val daemonRestore = if (!compareUi && !ShowcaseWorkspace.enabled) {
        RecordingController.restoreFromDaemonOnStartup()
    } else {
        RecordingController.DaemonRestoreResult()
    }
    MonitorHost.init(
        startPaused = compareUi || ShowcaseWorkspace.enabled,
        skipLegacyMigration = daemonRestore.queryFailed || daemonRestore.restoredCount > 0,
    )
    if (compareUi) AppLog.i(TAG, "新版对比使用本机配置，本次启动暂停自动监控")
    if (ShowcaseWorkspace.prepareIfEnabled()) {
        MonitorHost.store.updateConfig {
            it.copy(
                monitoringEnabled = false,
                minimizeToTrayOnClose = false,
                preventSleepWhileRecording = false,
                autoStartOnBoot = false,
                replayHotkeyEnabled = false,
            )
        }
    } else if (!compareUi) {
        com.liverec.desktop.core.WindowsAutoStart.syncWithConfig(MonitorHost.store.config.value.autoStartOnBoot)
    }
    if (startMinimized) {
        AppLog.i(TAG, "以 --minimized 静默模式启动，已驻留系统托盘")
    }
    com.liverec.desktop.translate.SubtitleKeys.migrateFromLegacyConfig(MonitorHost.config.value)
    com.liverec.desktop.translate.SubtitleGlossary.migrateLegacyPromptIfEmpty(MonitorHost.config.value.subtitleModel.glossaryPrompt)

    // 3. 扫描并自动救回崩溃残留分段（若后台查询失败则跳过以免误伤在录文件）+ 清理剪辑临时残骸
    val recovered = if (daemonRestore.queryFailed) {
        AppLog.w(TAG, "跳过启动孤儿分段恢复：轻后台会话查询未成功")
        0
    } else {
        RecordingStorage.recoverOrphans(
            excludedSessionDirs = if (daemonRestore.restoredCount > 0) RecordingController.activeSessionPaths() else emptySet(),
        )
    }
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
        runCatching { com.liverec.desktop.platform.BrowserCookieLoginClient.cleanupStaleProfiles() }
    }, "liverec-startup-sweep").apply {
        isDaemon = true
        start()
    }

    // 4. 全局快捷键不依赖窗口是否显示；退出钩子也要负责注销。
    val hotkeyManager = GlobalHotkeyManager(onTriggered = {
        ReplayController.saveActiveTargetReplay(viaHotkey = true)
    })
    Runtime.getRuntime().addShutdownHook(Thread {
        finishBackendShutdown(hotkeyManager)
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
        var isOpen by remember { mutableStateOf(!startMinimized) }
        var isExiting by remember { mutableStateOf(false) }
        var bringToFrontNonce by remember { mutableStateOf(0) }
        var mainWindowRef by remember { mutableStateOf<java.awt.Frame?>(null) }
        var multiViewPopoutWindowRef by remember { mutableStateOf<java.awt.Frame?>(null) }
        var multiViewPipWindowRef by remember { mutableStateOf<java.awt.Frame?>(null) }
        var editorPopoutWindowRef by remember { mutableStateOf<java.awt.Frame?>(null) }
        LaunchedEffect(Unit) {
            com.liverec.desktop.ui.editing.ClipEditorWindowController.syncFromConfig(
                MonitorHost.config.value.clipEditorLayout,
            )
        }
        // 尺寸单位是 dp，Compose 会按系统 DPI 自动换算物理像素。
        // AGENTS.md 要求最小 980x640 dp；本机 150% 缩放下即 1470x960 px，屏幕 1707x1067 能放下。
        val windowState = rememberWindowState(
            width = androidx.compose.ui.unit.Dp(1160f),
            height = androidx.compose.ui.unit.Dp(720f),
            position = WindowPosition.Aligned(androidx.compose.ui.Alignment.Center),
        )
        val latestActivateMainWindow by rememberUpdatedState<() -> Unit>({
            if (!isExiting) {
                isOpen = true
                windowState.isMinimized = false
                bringToFrontNonce++
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                mainWindowRef?.let(::bringFrameToFront)
            }
        })
        val activateMainWindow = remember { { latestActivateMainWindow() } }

        val latestHideMainWindow by rememberUpdatedState<() -> Unit>({
            if (!isExiting) {
                com.liverec.desktop.sniffer.ChannelsSnifferService.stopListening()
                isOpen = false
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            }
        })
        val hideMainWindow = remember { { latestHideMainWindow() } }

        val windowVisibleFlow = remember { MutableStateFlow(!startMinimized) }
        LaunchedEffect(isOpen, windowState.isMinimized) {
            windowVisibleFlow.value = isOpen && !windowState.isMinimized
        }

        val navigateToMainTab = remember {
            { tab: NavItem ->
                activateMainWindow()
                SwingUtilities.invokeLater { onNavRequested?.invoke(tab) }
            }
        }
        val latestOpenMultiView by rememberUpdatedState<() -> Unit>({
            SwingUtilities.invokeLater {
                val mvCur = com.liverec.desktop.multiview.MultiViewController.state.value
                val pip = multiViewPipWindowRef
                val popout = multiViewPopoutWindowRef
                when {
                    mvCur.pipMode && pip != null -> bringFrameToFront(pip)
                    mvCur.poppedOut && popout != null -> bringFrameToFront(popout)
                    else -> navigateToMainTab(NavItem.MULTIVIEW)
                }
            }
        })
        val latestFocusEditorPopout by rememberUpdatedState<() -> Unit>({
            SwingUtilities.invokeLater {
                editorPopoutWindowRef?.let(::bringFrameToFront)
            }
        })
        DisposableEffect(Unit) {
            com.liverec.desktop.ui.onOpenMultiViewRequested = { latestOpenMultiView() }
            com.liverec.desktop.ui.onFocusEditorPopoutWindowRequested = { latestFocusEditorPopout() }
            onDispose {
                com.liverec.desktop.ui.onOpenMultiViewRequested = null
                com.liverec.desktop.ui.onFocusEditorPopoutWindowRequested = null
            }
        }

        // 应用顶层只订阅主题模式与界面语言，避免录制/回放高频状态发射触发根部重组。
        val themeMode by remember {
            MonitorHost.config.map { it.themeMode }.distinctUntilChanged()
        }.collectAsState(initial = MonitorHost.config.value.themeMode)
        val appLanguageCode by remember {
            MonitorHost.config.map { it.appLanguage }.distinctUntilChanged()
        }.collectAsState(initial = MonitorHost.config.value.appLanguage)
        val currentLanguage = remember(appLanguageCode) { AppLanguage.fromCode(appLanguageCode) }
        val localizedWindowTitle = remember(currentLanguage, compareUi) {
            when {
                compareUi -> I18nCatalog.tr(currentLanguage, "西瓜录制 MeloCap · 新版对比")
                ShowcaseWorkspace.enabled -> I18nCatalog.tr(currentLanguage, "MeloCap · UI 体验预览")
                else -> I18nCatalog.tr(currentLanguage, "西瓜录制 - MeloCap")
            }
        }

        val appIconPainter = remember { createAppIconPainter() }
        // 托盘提前创建：开播通知回调（下面的 LaunchedEffect）要用它发气泡。
        val awtTray = remember {
            AwtTray(
                AwtTray.watermelonMultiResolutionIcon(),
                localizedWindowTitle,
                onActivate = activateMainWindow,
            )
        }
        val latestRequestExit by rememberUpdatedState<() -> Unit>({
            if (!isExiting) {
                isExiting = true
                isOpen = false
                awtTray.remove()
                kotlin.concurrent.thread(isDaemon = true, name = "LiveRec-Exit") {
                    finishBackendShutdown(hotkeyManager)
                    exitApplication()
                }
            }
        })
        val requestExit = remember { { latestRequestExit() } }
        val latestRequestDetachExit by rememberUpdatedState<() -> Unit>({
            if (!isExiting) {
                detachExitRequested.set(true)
                isExiting = true
                isOpen = false
                awtTray.remove()
                kotlin.concurrent.thread(isDaemon = true, name = "LiveRec-DetachExit") {
                    finishBackendShutdown(hotkeyManager)
                    exitApplication()
                }
            }
        })
        val requestDetachExit = remember { { latestRequestDetachExit() } }
        var pendingUpdateInfo by remember { mutableStateOf<RemoteUpdateInfo?>(null) }

        // 注册多进程单实例唤醒回调：当用户再次双击快捷方式或 bat 时，立即唤醒窗口至最前
        LaunchedEffect(Unit) {
            onWakeRequested = activateMainWindow
        }

        // 启动静默检查更新。延迟 5 秒：启动那一瞬间正在建窗口、恢复录制段、
        // 拉监控循环，抢在这时发网络请求只会让启动更慢。失败静默忽略（断网不该弹框）。
        LaunchedEffect(Unit) {
            if (compareUi || ShowcaseWorkspace.enabled) return@LaunchedEffect
            kotlinx.coroutines.delay(5_000)
            val result = runCatching {
                com.liverec.desktop.core.UpdateChecker()
                    .checkForUpdate(
                        currentVersionCode = AppVersion.CODE,
                        currentVersionName = AppVersion.NAME,
                    )
            }.getOrNull()
            if (result is com.liverec.desktop.core.UpdateCheckResult.HasUpdate) {
                val notifyCode = if (result.info.versionCode > 0) {
                    result.info.versionCode
                } else {
                    com.liverec.desktop.core.semVerToNotificationCode(result.info.versionName)
                }
                val seen = MonitorHost.store.lastNotifiedUpdateCode.value
                if (result.info.forceUpdate || (notifyCode > 0 && notifyCode > seen)) {
                    if (!result.info.forceUpdate && notifyCode > 0) {
                        MonitorHost.store.markUpdateNotified(notifyCode)
                    }
                    pendingUpdateInfo = result.info
                }
            }
        }

        // 挂载开播桌面气泡通知
        LaunchedEffect(Unit) {
            MonitorHost.onLiveDetected = { streamer ->
                val cfg = MonitorHost.store.config.value
                if (cfg.desktopNotificationOnLive) {
                    val lang = AppLanguage.fromCode(cfg.appLanguage)
                    val title = I18nCatalog.format(lang, "【开播通知】{0}", streamer.displayName.ifBlank { streamer.roomId })
                    val desc = when (streamer.liveMode) {
                        LiveTriggerMode.FULL_RECORD -> I18nCatalog.tr(lang, "已触发自动开录流…")
                        LiveTriggerMode.INSTANT_REPLAY -> I18nCatalog.tr(lang, "已开启即时回放缓冲…")
                        LiveTriggerMode.WATCH_ONLY -> I18nCatalog.tr(lang, "开播中，未设置自动录制")
                    }
                    awtTray.notify(title, desc)
                }
            }

            // 撤下已不适用的开播卡片（包括下播、开录、改为即时回放或已被删除的房间）。
            // 按 ID 静默撤窗不写入用户关闭记账，同时清掉旧场次记账避免阻挡下一场提醒。
            MonitorHost.onAlertsSettled = { streamerIds ->
                LiveAlertPopupManager.dismissByIds(streamerIds)
                SwingUtilities.invokeLater { LiveAlertPopupManager.forgetDismissals(streamerIds) }
            }

            // 只监控的房间不会自动开始录制或回放，提醒的去重与撤销由 MonitorHost 记账。
            MonitorHost.onWatchOnlyLive = { streamer ->
                // 1. 在所有屏幕的右下方同时弹出悬浮卡片
                LiveAlertPopupManager.showAlertOnAllScreens(streamer)

                // 2. Windows 系统托盘气泡通知
                val cfg = MonitorHost.store.config.value
                if (cfg.desktopNotificationOnLive) {
                    val lang = AppLanguage.fromCode(cfg.appLanguage)
                    awtTray.notify(
                        I18nCatalog.format(lang, "【开播提醒】{0}", streamer.label),
                        I18nCatalog.tr(lang, "正在直播中！当前设为仅检测提醒，未自动录制"),
                    )
                }
            }
        }

        // 托盘状态在后台流里派生去重后直接更新，不在 application {} 顶层收集高频会话流。
        LaunchedEffect(awtTray, hotkeyManager) {
            val daemonTrayHandedBack = java.util.concurrent.atomic.AtomicBoolean(false)
            val activeRecordingsFlow = RecordingController.sessions
                .map { list ->
                    list.filter { it.phase == Phase.PREPARING || it.phase == Phase.RECORDING }
                        .map { TrayRecordingEntry(it.key, it.label) }
                }
                .distinctUntilChanged()
            val forwardCaptureFlow = MonitorHost.config
                .map { it.replayHotkeyAction == ReplayHotkeyAction.FORWARD_CAPTURE }
                .distinctUntilChanged()
            val replaySummaryFlow = combine(
                ReplayController.sessions,
                ReplayController.pinnedTargetKey,
                ReplayController.selectedTargetKey,
                forwardCaptureFlow,
            ) { replaySessions, pinnedKey, selectedKey, isForwardCapture ->
                // 只按可保存会话的键和名称更新菜单，缓冲时长和码率刷新不触发重绘。
                val targets = replaySessions
                    .filter { it.phase == ReplayPhase.BUFFERING }
                    .map { it.key to it.label }
                val targetCapturing = isForwardCapture &&
                    selectHotkeyTarget(replaySessions, pinnedKey, selectedKey)?.manualCapturing == true
                TrayReplaySummary(
                    targets = targets,
                    isForwardCapture = isForwardCapture,
                    targetCapturing = targetCapturing,
                )
            }.distinctUntilChanged()
            val monitorCountsFlow = combine(MonitorHost.streamers, MonitorHost.statuses) { streamers, statuses ->
                val live = streamers.count { streamer ->
                    val phase = statuses[streamer.id]?.phase
                    phase == MonitorPhase.RECORDING ||
                        phase == MonitorPhase.REPLAY_BUFFERING ||
                        phase == MonitorPhase.WATCH_ONLY ||
                        phase == MonitorPhase.QUEUED ||
                        phase == MonitorPhase.SKIPPED
                }
                TrayMonitorCounts(totalStreamers = streamers.size, liveStreamers = live)
            }.distinctUntilChanged()
            val multiViewWindowFlow = com.liverec.desktop.multiview.MultiViewController.state
                .map { Triple(it.poppedOut, it.pipMode, it.pipClickThrough) }
                .distinctUntilChanged()
            val editorPopoutFlow = com.liverec.desktop.ui.editing.ClipEditorWindowController.state
                .map { it.poppedOut }
                .distinctUntilChanged()
            val uiFlagsFlow = combine(
                MonitorHost.config.map { (it.themeMode != "light") to AppLanguage.fromCode(it.appLanguage) }.distinctUntilChanged(),
                windowVisibleFlow,
                multiViewWindowFlow,
                editorPopoutFlow,
            ) { (isDark, lang), visible, (mvPopped, mvPip, mvClickThrough), editorPopped ->
                TrayUiFlags(
                    isDark = isDark,
                    language = lang,
                    windowVisible = visible,
                    multiViewPoppedOut = mvPopped,
                    multiViewPipMode = mvPip,
                    multiViewPipClickThrough = mvClickThrough,
                    editorPoppedOut = editorPopped,
                )
            }.distinctUntilChanged()

            val headlessEligibleFlow = combine(
                MonitorHost.streamers,
                MonitorHost.config,
            ) { list, cfg ->
                if (!compareUi && !ShowcaseWorkspace.enabled &&
                    cfg.recordingBackendMode != com.liverec.desktop.data.MonitorConfig.RECORDING_BACKEND_IN_PROCESS
                ) {
                    RecordingController.countEligibleHeadlessMonitorRooms(list, cfg.monitoringEnabled)
                } else {
                    0
                }
            }.distinctUntilChanged()

            combine(
                combine(
                    activeRecordingsFlow,
                    combine(RecordingController.detachableRecordingCount, headlessEligibleFlow) { d, h -> d to h },
                ) { recs, (det, h) -> Triple(recs, det, h) },
                replaySummaryFlow,
                monitorCountsFlow,
                combine(hotkeyManager.status, MonitorHost.running) { hk, running -> hk to running }.distinctUntilChanged(),
                uiFlagsFlow,
            ) { (activeRecs, detachableCount, headlessEligibleCount), replay, counts, (hotkeyStatus, isMonitoring), ui ->
                TraySnapshot(
                    activeRecordings = activeRecs,
                    replay = replay,
                    monitorCounts = counts,
                    hotkeyStatus = hotkeyStatus,
                    isMonitoring = isMonitoring,
                    ui = ui,
                    detachableCount = detachableCount,
                    headlessEligibleCount = headlessEligibleCount,
                )
            }.distinctUntilChanged().collect { snapshot ->
                if (isExiting || shutdownExecuted.get()) return@collect
                if (daemonTrayHandedBack.compareAndSet(false, true)) {
                    withContext(Dispatchers.IO) {
                        com.liverec.desktop.recorder.DaemonRuntime.hideDaemonTray()
                    }
                }
                val lang = snapshot.ui.language
                val activeRecs = snapshot.activeRecordings
                val recordingCount = activeRecs.size
                val replayTargets = snapshot.replay.targets
                val replayCount = replayTargets.size
                val isMonitoring = snapshot.isMonitoring
                val isForwardCapture = snapshot.replay.isForwardCapture
                val targetCapturing = snapshot.replay.targetCapturing
                val totalStreamers = snapshot.monitorCounts.totalStreamers
                val liveStreamers = snapshot.monitorCounts.liveStreamers

                val statusBadge = when {
                    recordingCount > 0 -> I18nCatalog.format(lang, "录制 {0} 路", recordingCount)
                    replayCount > 0 -> I18nCatalog.format(lang, "回放 {0} 路", replayCount)
                    isMonitoring -> I18nCatalog.tr(lang, "监控中")
                    else -> I18nCatalog.tr(lang, "已暂停")
                }
                val traySubtitle = when {
                    recordingCount > 0 && replayCount > 0 ->
                        I18nCatalog.format(lang, "录制 {0} 路 · 回放 {1} 路", recordingCount, replayCount)
                    recordingCount > 0 ->
                        I18nCatalog.format(lang, "正在录制 · {0} 路", recordingCount)
                    replayCount > 0 ->
                        I18nCatalog.format(lang, "回放缓冲 · {0} 路", replayCount)
                    isMonitoring && totalStreamers > 0 && liveStreamers > 0 ->
                        I18nCatalog.format(lang, "监控 {0} 位主播 · {1} 位在线", totalStreamers, liveStreamers)
                    isMonitoring && totalStreamers > 0 ->
                        I18nCatalog.format(lang, "监控 {0} 位主播 · 待机", totalStreamers)
                    isMonitoring ->
                        I18nCatalog.tr(lang, "自动调度中 · 待机")
                    else ->
                        I18nCatalog.tr(lang, "调度已暂停")
                }
                val trayStatusColor = when {
                    recordingCount > 0 -> java.awt.Color(StatusColors.Recording.toArgb(), true)
                    replayCount > 0 -> java.awt.Color(StatusColors.Info.toArgb(), true)
                    isMonitoring -> java.awt.Color(0x24, 0x8A, 0x3D)
                    else -> java.awt.Color(StatusColors.Offline.toArgb(), true)
                }
                val iconBadge = when {
                    recordingCount > 0 -> TrayIconBadge.RECORDING
                    replayCount > 0 -> TrayIconBadge.REPLAY
                    !isMonitoring -> TrayIconBadge.PAUSED
                    else -> TrayIconBadge.NONE
                }
                val hotkeyLabel = (snapshot.hotkeyStatus as? HotkeyStatus.Registered)?.spec?.displayText
                val header = TrayHeaderInfo(
                    appName = I18nCatalog.tr(lang, "西瓜录制"),
                    subtitle = traySubtitle,
                    statusBadge = statusBadge,
                    statusColor = trayStatusColor,
                )

                awtTray.update(
                    tooltip = I18nCatalog.format(lang, "西瓜录制 MeloCap · {0}", traySubtitle),
                    header = header,
                    isDark = snapshot.ui.isDark,
                    iconBadge = iconBadge,
                    items = buildList {
                        if (activeRecs.isNotEmpty()) {
                            add(TrayMenuEntry.SectionHeader(I18nCatalog.format(lang, "正在录制 ({0})", activeRecs.size)))
                            activeRecs.take(3).forEach { rec ->
                                add(
                                    TrayMenuEntry.Action(
                                        label = rec.label,
                                        icon = TrayMenuIcon.RECORDING_DOT,
                                        badgeText = I18nCatalog.tr(lang, "查看"),
                                        badgeTone = TrayBadgeTone.RECORDING,
                                        onClick = { navigateToMainTab(NavItem.MONITOR) },
                                    ),
                                )
                            }
                            if (activeRecs.size > 3) {
                                add(
                                    TrayMenuEntry.Action(
                                        label = I18nCatalog.format(lang, "还有 {0} 路正在录制…", activeRecs.size - 3),
                                        icon = TrayMenuIcon.RECORDING_DOT,
                                        onClick = { navigateToMainTab(NavItem.MONITOR) },
                                    ),
                                )
                            }
                            add(TrayMenuEntry.Separator)
                        }

                        add(
                            TrayMenuEntry.Action(
                                label = if (snapshot.ui.windowVisible) {
                                    I18nCatalog.tr(lang, "隐藏到托盘")
                                } else {
                                    I18nCatalog.tr(lang, "显示主窗口")
                                },
                                icon = TrayMenuIcon.WINDOW,
                                onClick = if (snapshot.ui.windowVisible) hideMainWindow else activateMainWindow,
                            ),
                        )
                        if (snapshot.ui.multiViewPipClickThrough) {
                            add(
                                TrayMenuEntry.Action(
                                    label = I18nCatalog.tr(lang, "关闭监控室鼠标穿透"),
                                    icon = TrayMenuIcon.MULTIVIEW,
                                    badgeText = I18nCatalog.tr(lang, "穿透中"),
                                    badgeTone = TrayBadgeTone.WARNING,
                                    onClick = {
                                        com.liverec.desktop.multiview.MultiViewController.setPipClickThrough(false)
                                    },
                                ),
                            )
                        }
                        add(
                            TrayMenuEntry.Action(
                                label = I18nCatalog.tr(lang, "多画面监控室"),
                                icon = TrayMenuIcon.MULTIVIEW,
                                badgeText = when {
                                    snapshot.ui.multiViewPipMode -> I18nCatalog.tr(lang, "画中画")
                                    snapshot.ui.multiViewPoppedOut -> I18nCatalog.tr(lang, "独立窗")
                                    else -> null
                                },
                                badgeTone = TrayBadgeTone.ACCENT,
                                onClick = {
                                    val mvCur = com.liverec.desktop.multiview.MultiViewController.state.value
                                    val pip = multiViewPipWindowRef
                                    val popout = multiViewPopoutWindowRef
                                    when {
                                        mvCur.pipMode && pip != null -> bringFrameToFront(pip)
                                        mvCur.poppedOut && popout != null -> bringFrameToFront(popout)
                                        else -> navigateToMainTab(NavItem.MULTIVIEW)
                                    }
                                },
                            ),
                        )
                        if (snapshot.ui.editorPoppedOut) {
                            add(
                                TrayMenuEntry.Action(
                                    label = I18nCatalog.tr(lang, "剪辑工作台"),
                                    icon = TrayMenuIcon.WINDOW,
                                    badgeText = I18nCatalog.tr(lang, "独立窗"),
                                    badgeTone = TrayBadgeTone.ACCENT,
                                    onClick = {
                                        val editorPop = editorPopoutWindowRef
                                        if (editorPop != null) {
                                            bringFrameToFront(editorPop)
                                        } else {
                                            navigateToMainTab(NavItem.EDITING)
                                        }
                                    },
                                ),
                            )
                        }
                        add(
                            TrayMenuEntry.Action(
                                label = if (isMonitoring) I18nCatalog.tr(lang, "暂停监控") else I18nCatalog.tr(lang, "启动监控"),
                                icon = if (isMonitoring) TrayMenuIcon.PAUSE else TrayMenuIcon.PLAY,
                                badgeText = if (isMonitoring) I18nCatalog.tr(lang, "运行中") else I18nCatalog.tr(lang, "已暂停"),
                                badgeTone = if (isMonitoring) TrayBadgeTone.LIVE else TrayBadgeTone.NEUTRAL,
                                onClick = { if (isMonitoring) MonitorHost.stop() else MonitorHost.start() },
                            ),
                        )
                        add(
                            TrayMenuEntry.Action(
                                label = I18nCatalog.tr(lang, "立即检测全部主播"),
                                icon = TrayMenuIcon.REFRESH,
                                badgeText = if (totalStreamers > 0) "$totalStreamers" else null,
                                enabled = totalStreamers > 0,
                                onClick = { MonitorHost.streamers.value.forEach { MonitorHost.checkNow(it.id) } },
                            ),
                        )

                        if (replayCount > 0) {
                            add(TrayMenuEntry.Separator)
                            val actionTitle = when {
                                targetCapturing -> I18nCatalog.tr(lang, "前瞻抓拍中...")
                                isForwardCapture -> I18nCatalog.tr(lang, "前瞻抓拍即时回放")
                                else -> I18nCatalog.tr(lang, "保存即时回放")
                            }
                            add(
                                TrayMenuEntry.Action(
                                    label = actionTitle,
                                    icon = TrayMenuIcon.REPLAY,
                                    badgeText = hotkeyLabel,
                                    badgeTone = TrayBadgeTone.ACCENT,
                                    onClick = { ReplayController.saveActiveTargetReplay(viaHotkey = false) },
                                ),
                            )
                            if (replayCount >= 2) {
                                replayTargets.take(3).forEach { (key, label) ->
                                    add(
                                        TrayMenuEntry.Action(
                                            label = I18nCatalog.format(lang, "保存回放：{0}", label),
                                            icon = TrayMenuIcon.REPLAY,
                                            onClick = { ReplayController.saveReplay(key, viaHotkey = false) },
                                        ),
                                    )
                                }
                                add(
                                    TrayMenuEntry.Action(
                                        label = I18nCatalog.tr(lang, "保存全部回放"),
                                        icon = TrayMenuIcon.REPLAY,
                                        badgeText = if (replayCount > 3) "$replayCount" else null,
                                        onClick = { ReplayController.saveAllReplays(viaHotkey = false) },
                                    ),
                                )
                            }
                        }

                        add(TrayMenuEntry.Separator)
                        add(
                            TrayMenuEntry.Action(
                                label = I18nCatalog.tr(lang, "打开录制目录"),
                                icon = TrayMenuIcon.FOLDER,
                                onClick = { DesktopUtils.openDirectory(RecordingStorage.root(), createIfMissing = true) },
                            ),
                        )
                        add(
                            TrayMenuEntry.Action(
                                label = I18nCatalog.tr(lang, "打开设置"),
                                icon = TrayMenuIcon.SETTINGS,
                                onClick = { navigateToMainTab(NavItem.SETTINGS) },
                            ),
                        )
                        add(TrayMenuEntry.Separator)
                        if (snapshot.detachableCount > 0 || snapshot.headlessEligibleCount > 0) {
                            val detachBadge = when {
                                snapshot.detachableCount > 0 && snapshot.headlessEligibleCount > 0 ->
                                    I18nCatalog.format(lang, "保活 {0} · 盯 {1}", snapshot.detachableCount, snapshot.headlessEligibleCount)
                                snapshot.detachableCount > 0 ->
                                    I18nCatalog.format(lang, "保活 {0} 路", snapshot.detachableCount)
                                else ->
                                    I18nCatalog.format(lang, "盯 {0} 人", snapshot.headlessEligibleCount)
                            }
                            add(
                                TrayMenuEntry.Action(
                                    label = I18nCatalog.tr(lang, "退出界面（后台挂机）"),
                                    icon = TrayMenuIcon.WINDOW,
                                    badgeText = detachBadge,
                                    badgeTone = TrayBadgeTone.LIVE,
                                    onClick = requestDetachExit,
                                ),
                            )
                        }
                        add(
                            TrayMenuEntry.Action(
                                label = I18nCatalog.tr(lang, "退出程序"),
                                icon = TrayMenuIcon.POWER,
                                badgeText = if (recordingCount > 0) I18nCatalog.format(lang, "含 {0} 路录制", recordingCount) else null,
                                badgeTone = TrayBadgeTone.WARNING,
                                danger = true,
                                onClick = requestExit,
                            ),
                        )
                    },
                )
            }
        }

        LaunchedEffect(awtTray, windowState) {
            ReplayController.saveEvents.collect { event ->
                val lang = AppLanguage.fromCode(MonitorHost.store.config.value.appLanguage)
                when (event) {
                    is ReplaySaveEvent.Saved -> {
                        if (isOpen && !windowState.isMinimized && !event.viaHotkey) return@collect
                        val rawReason = event.triggerReason?.trim()?.takeIf { it.isNotEmpty() }
                        val reason = rawReason?.let { " · $it" }.orEmpty()
                        val duration = Format.formatDuration(event.durationMillis, lang)
                        val bytes = Format.formatBytes(event.sizeBytes)
                        if (event.autoTriggered) {
                            awtTray.notify(
                                I18nCatalog.tr(lang, "弹幕激增 · 已自动保存回放"),
                                "${event.label} · $duration · $bytes$reason",
                            )
                        } else if (rawReason != null && rawReason.startsWith("前瞻抓拍")) {
                            val detail = rawReason.removePrefix("前瞻抓拍").trimStart(' ', '·')
                                .takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
                            awtTray.notify(
                                I18nCatalog.tr(lang, "前瞻抓拍已完成"),
                                "${event.label} · $duration · $bytes$detail",
                            )
                        } else {
                            awtTray.notify(
                                I18nCatalog.tr(lang, "即时回放已保存"),
                                I18nCatalog.format(lang, "{0} · 最近 {1} · {2}{3}", event.label, duration, bytes, reason),
                            )
                        }
                    }
                    is ReplaySaveEvent.Failed -> {
                        if (!event.viaHotkey) return@collect
                        awtTray.notify(I18nCatalog.tr(lang, "即时回放保存失败"), event.reason)
                    }
                }
            }
        }

        LaunchedEffect(hotkeyManager) {
            // 冷启动即水合监控室配置（非活跃态不会启动任何解码器），确保重启/静默托盘启动后监控室 5 组全局热键立即注册生效
            com.liverec.desktop.multiview.MultiViewController.ensureStarted()
            val replayFlow = MonitorHost.config
                .map { it.replayHotkeyEnabled to it.replayHotkey }
                .distinctUntilChanged()
            val multiViewHotkeyFlow = com.liverec.desktop.multiview.MultiViewController.state
                .map {
                    listOf(
                        it.hotkeysEnabled,
                        it.hotkeyMute,
                        it.hotkeyNextAudio,
                        it.hotkeyMarker,
                        it.hotkeySnapshot,
                        it.hotkeyClickThrough,
                    )
                }
                .distinctUntilChanged()
            combine(replayFlow, multiViewHotkeyFlow) { replay, mv -> replay to mv }
                .collect { (replay, mv) ->
                    val (replayEnabled, replayHotkey) = replay
                    val mvEnabled = mv[0] as Boolean
                    val bindings = listOf(
                        HotkeyBinding(
                            id = GlobalHotkeyManager.DEFAULT_BINDING_ID,
                            enabled = replayEnabled,
                            hotkeyText = replayHotkey,
                            onTriggered = { ReplayController.saveActiveTargetReplay(viaHotkey = true) },
                        ),
                        HotkeyBinding(
                            id = com.liverec.desktop.ui.screens.MV_HOTKEY_MUTE,
                            enabled = mvEnabled,
                            hotkeyText = mv[1] as String,
                            onTriggered = { com.liverec.desktop.multiview.MultiViewController.toggleGlobalMute() },
                        ),
                        HotkeyBinding(
                            id = com.liverec.desktop.ui.screens.MV_HOTKEY_NEXT_AUDIO,
                            enabled = mvEnabled,
                            hotkeyText = mv[2] as String,
                            onTriggered = { com.liverec.desktop.multiview.MultiViewController.cycleNextAudioSlot() },
                        ),
                        HotkeyBinding(
                            id = com.liverec.desktop.ui.screens.MV_HOTKEY_MARKER,
                            enabled = mvEnabled,
                            hotkeyText = mv[3] as String,
                            onTriggered = { com.liverec.desktop.multiview.MultiViewController.triggerActiveSlotLiveMarker() },
                        ),
                        HotkeyBinding(
                            id = com.liverec.desktop.ui.screens.MV_HOTKEY_SNAPSHOT,
                            enabled = mvEnabled,
                            hotkeyText = mv[4] as String,
                            onTriggered = { com.liverec.desktop.multiview.MultiViewController.triggerActiveSlotSnapshot() },
                        ),
                        HotkeyBinding(
                            id = com.liverec.desktop.ui.screens.MV_HOTKEY_CLICK_THROUGH,
                            enabled = mvEnabled,
                            hotkeyText = mv[5] as String,
                            onTriggered = {
                                val cur = com.liverec.desktop.multiview.MultiViewController.state.value.pipClickThrough
                                com.liverec.desktop.multiview.MultiViewController.setPipClickThrough(!cur)
                            },
                        ),
                    )
                    // 注册线程首次启动可能需要等待，不能阻塞窗口。
                    withContext(Dispatchers.IO) { hotkeyManager.updateBindings(bindings, replaceAll = true) }
                }
        }

        DisposableEffect(Unit) {
            onDispose { awtTray.remove() }
        }

        val latestCloseWindowAction by rememberUpdatedState<() -> Unit>({
            val minimize = MonitorHost.config.value.minimizeToTrayOnClose
            AppLog.i(TAG, "收到窗口关闭请求（minimizeToTrayOnClose=$minimize）")
            if (minimize) {
                com.liverec.desktop.sniffer.ChannelsSnifferService.stopListening()
                isOpen = false
            } else {
                requestExit()
            }
        })
        val closeWindowAction = remember { { latestCloseWindowAction() } }

        Window(
            visible = isOpen,
            onCloseRequest = closeWindowAction,
            state = windowState,
            undecorated = true,
            title = localizedWindowTitle,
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
            LaunchedEffect(window) {
                window.minimumSize = java.awt.Dimension(980, 640)
                // 关闭 Compose 内置的未合批 8dp 边缘缩放器，统一由单帧合并的 WindowEdgeResizeHandles 接管，避免每次原始鼠标移动触发双份 D3D SwapChain 重建
                (window as? androidx.compose.ui.awt.ComposeWindow)?.undecoratedResizerThickness = androidx.compose.ui.unit.Dp(0f)
            }
            var loggedSkikoRenderInfo by remember { mutableStateOf(false) }
            // 窗口首次真正显示后的首帧落地时再将初始 Aligned(Center) 固化为绝对坐标并记录 Skiko 实际绑定的物理显卡，
            // 兼容 --minimized 静默启动后再从托盘唤出的场景，避免拉伸右/下边时被系统重新居中拽回或日志记录未初始化状态。
            LaunchedEffect(window, isOpen) {
                if (isOpen) {
                    androidx.compose.runtime.withFrameNanos { }
                    if (window.isShowing) {
                        if (windowState.position is WindowPosition.Aligned) {
                            windowState.position = WindowPosition(
                                x = androidx.compose.ui.unit.Dp(window.x.toFloat()),
                                y = androidx.compose.ui.unit.Dp(window.y.toFloat()),
                            )
                        }
                        if (!loggedSkikoRenderInfo && logWindowSkikoRenderInfo(window)) {
                            loggedSkikoRenderInfo = true
                        }
                    }
                }
            }
            val isDarkTheme = themeMode != "light"
            var playerFullscreen by remember { mutableStateOf(false) }
            var lastAppliedDarkTheme by remember { mutableStateOf<Boolean?>(null) }
            LaunchedEffect(isOpen, isDarkTheme, playerFullscreen) {
                if (isOpen) {
                    val themeChanged = lastAppliedDarkTheme != null && lastAppliedDarkTheme != isDarkTheme
                    // 仅在运行时切换主题时延迟到扩散动效收尾后再调 dwmapi；全屏切换立刻同步圆角避免露缝
                    if (themeChanged) {
                        kotlinx.coroutines.delay(com.liverec.desktop.ui.components.AppMotion.ThemeRevealDurationMs.toLong() + 60L)
                    }
                    lastAppliedDarkTheme = isDarkTheme
                    val caption = if (isDarkTheme) {
                        com.liverec.desktop.ui.theme.DarkAppColors.sidebarBackground
                    } else {
                        com.liverec.desktop.ui.theme.LightAppColors.sidebarBackground
                    }
                    com.liverec.desktop.ui.WindowsWindowTheme.apply(
                        window = window,
                        isDark = isDarkTheme,
                        captionColor = caption,
                        roundedCorners = !playerFullscreen,
                    )
                }
            }
            LaunchedEffect(isOpen, bringToFrontNonce) {
                if (isOpen) {
                    bringFrameToFront(window)
                }
            }
            androidx.compose.runtime.CompositionLocalProvider(
                com.liverec.desktop.ui.screens.LocalMultiViewHotkeyStatuses provides hotkeyManager.statuses,
            ) {
                MainWindow(
                    windowState = windowState,
                    windowVisible = isOpen && !windowState.isMinimized,
                    onExitComparison = if (compareUi) requestExit else null,
                    initialPlayback = startupPlayback,
                    windowScope = this,
                    onCloseWindow = closeWindowAction,
                    hotkeyStatusFlow = hotkeyManager.status,
                    onPlayerFullscreenChanged = { playerFullscreen = it },
                )
            }

            if (isOpen) {
                StartupUpdateDialog(
                    updateInfo = pendingUpdateInfo,
                    themeMode = themeMode,
                    language = currentLanguage,
                    onDismiss = { pendingUpdateInfo = null },
                )
            }
        }

        val multiViewPopoutMeta by remember {
            com.liverec.desktop.multiview.MultiViewController.state
                .map {
                    listOf(
                        it.poppedOut,
                        it.popoutAlwaysOnTop,
                        it.popoutWidthDp,
                        it.popoutHeightDp,
                        it.popoutX,
                        it.popoutY,
                    )
                }
                .distinctUntilChanged()
        }.collectAsState(initial = listOf(false, false, 1200, 740, null, null))
        val multiViewPoppedOut = multiViewPopoutMeta[0] as Boolean
        val multiViewAlwaysOnTop = multiViewPopoutMeta[1] as Boolean
        val popoutSavedW = multiViewPopoutMeta[2] as Int
        val popoutSavedH = multiViewPopoutMeta[3] as Int
        val popoutSavedX = multiViewPopoutMeta[4] as Int?
        val popoutSavedY = multiViewPopoutMeta[5] as Int?
        if (multiViewPoppedOut && !isExiting) {
            val initialPopoutPos = remember {
                val sx = popoutSavedX
                val sy = popoutSavedY
                if (sx != null && sy != null) {
                    val screens = runCatching {
                        java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map {
                            it.defaultConfiguration.bounds
                        }
                    }.getOrDefault(emptyList())
                    val visibleOnAnyScreen = screens.any { b ->
                        sx + popoutSavedW > b.x + 80 &&
                            sx < b.x + b.width - 80 &&
                            sy >= b.y - 12 &&
                            sy < b.y + b.height - 60
                    }
                    if (visibleOnAnyScreen) {
                        WindowPosition(
                            x = androidx.compose.ui.unit.Dp(sx.toFloat()),
                            y = androidx.compose.ui.unit.Dp(sy.toFloat()),
                        )
                    } else {
                        WindowPosition.Aligned(androidx.compose.ui.Alignment.Center)
                    }
                } else {
                    WindowPosition.Aligned(androidx.compose.ui.Alignment.Center)
                }
            }
            val popoutState = rememberWindowState(
                width = androidx.compose.ui.unit.Dp(popoutSavedW.toFloat()),
                height = androidx.compose.ui.unit.Dp(popoutSavedH.toFloat()),
                position = initialPopoutPos,
            )
            var popoutWindowRef by remember { mutableStateOf<java.awt.Window?>(null) }
            var popoutBorderlessFullscreen by remember { mutableStateOf(false) }
            var popoutFullscreenSnapshot by remember {
                mutableStateOf<com.liverec.desktop.ui.components.WindowsNativeWindowOps.BorderlessFullscreenSnapshot?>(null)
            }
            var popoutPreFullscreenPlacement by remember { mutableStateOf(WindowPlacement.Floating) }
            val popoutFullscreen = popoutBorderlessFullscreen || popoutState.placement == WindowPlacement.Fullscreen
            val setPopoutFullscreen: (Boolean) -> Unit = { next ->
                val win = popoutWindowRef
                if (next) {
                    if (!popoutFullscreen) {
                        val snapshot = if (win != null && com.sun.jna.Platform.isWindows()) {
                            com.liverec.desktop.ui.components.WindowsNativeWindowOps.enterBorderlessFullscreen(win)
                        } else {
                            null
                        }
                        if (snapshot != null) {
                            popoutFullscreenSnapshot = snapshot
                            popoutBorderlessFullscreen = true
                        } else {
                            if (popoutState.placement != WindowPlacement.Fullscreen) {
                                popoutPreFullscreenPlacement = popoutState.placement
                            }
                            popoutState.placement = WindowPlacement.Fullscreen
                        }
                    }
                } else {
                    val snapshot = popoutFullscreenSnapshot
                    if (snapshot != null) {
                        if (win != null) {
                            val exited = com.liverec.desktop.ui.components.WindowsNativeWindowOps.exitBorderlessFullscreen(win, snapshot)
                            if (!exited) {
                                AppLog.w(TAG, "独立监控室退出无边框全屏返回失败，已重置全屏状态")
                            }
                        }
                        popoutFullscreenSnapshot = null
                        popoutBorderlessFullscreen = false
                    }
                    if (popoutState.placement == WindowPlacement.Fullscreen) {
                        popoutState.placement = popoutPreFullscreenPlacement
                    }
                }
            }
            LaunchedEffect(popoutState.size, popoutState.position, popoutState.placement, popoutState.isMinimized, popoutFullscreen) {
                if (!popoutFullscreen &&
                    !popoutState.isMinimized &&
                    popoutState.placement == WindowPlacement.Floating &&
                    popoutState.size.width != androidx.compose.ui.unit.Dp.Unspecified &&
                    popoutState.size.height != androidx.compose.ui.unit.Dp.Unspecified
                ) {
                    kotlinx.coroutines.delay(500L)
                    val win = popoutWindowRef
                    val extState = (win as? java.awt.Frame)?.extendedState ?: 0
                    val isMaximizedNow = (extState and java.awt.Frame.MAXIMIZED_BOTH) != 0
                    val isIconifiedNow = (extState and java.awt.Frame.ICONIFIED) != 0
                    if (win != null &&
                        win.isShowing &&
                        !popoutFullscreen &&
                        !popoutState.isMinimized &&
                        !isMaximizedNow &&
                        !isIconifiedNow &&
                        win.x > -16_000 &&
                        win.y > -16_000 &&
                        popoutState.placement == WindowPlacement.Floating
                    ) {
                        com.liverec.desktop.multiview.MultiViewController.savePopoutBounds(
                            x = win.x,
                            y = win.y,
                            widthDp = win.width,
                            heightDp = win.height,
                        )
                    }
                }
            }
            Window(
                onCloseRequest = { com.liverec.desktop.multiview.MultiViewController.setPoppedOut(false) },
                state = popoutState,
                alwaysOnTop = multiViewAlwaysOnTop,
                title = I18nCatalog.tr(currentLanguage, "西瓜录制 · 多画面监控室"),
                icon = appIconPainter,
                onKeyEvent = { event ->
                    if (event.type == androidx.compose.ui.input.key.KeyEventType.KeyDown) {
                        when (event.key) {
                            androidx.compose.ui.input.key.Key.F11 -> {
                                setPopoutFullscreen(!popoutFullscreen)
                                true
                            }
                            androidx.compose.ui.input.key.Key.Escape -> {
                                if (com.liverec.desktop.multiview.MultiViewController.state.value.focusedSlotIndex != null) {
                                    com.liverec.desktop.multiview.MultiViewController.clearFocusSlot()
                                    true
                                } else if (popoutFullscreen) {
                                    setPopoutFullscreen(false)
                                    true
                                } else {
                                    false
                                }
                            }
                            else -> false
                        }
                    } else {
                        false
                    }
                },
            ) {
                LaunchedEffect(window) {
                    window.minimumSize = java.awt.Dimension(760, 480)
                    // 副屏首帧落地后将初始居中定位固化为绝对坐标，避免拖拽边缘缩放时被系统居中拽回
                    if (popoutState.position is WindowPosition.Aligned) {
                        androidx.compose.runtime.withFrameNanos { }
                        if (popoutState.position is WindowPosition.Aligned && window.isShowing) {
                            popoutState.position = WindowPosition(
                                x = androidx.compose.ui.unit.Dp(window.x.toFloat()),
                                y = androidx.compose.ui.unit.Dp(window.y.toFloat()),
                            )
                        }
                    }
                }
                DisposableEffect(window) {
                    multiViewPopoutWindowRef = window
                    popoutWindowRef = window
                    onDispose {
                        if (multiViewPopoutWindowRef === window) multiViewPopoutWindowRef = null
                        if (popoutWindowRef === window) popoutWindowRef = null
                        popoutFullscreenSnapshot = null
                        popoutBorderlessFullscreen = false
                    }
                }
                val popoutDark = themeMode != "light"
                val popoutCard3d by remember {
                    MonitorHost.config.map { it.card3dEffectsEnabled }.distinctUntilChanged()
                }.collectAsState(initial = MonitorHost.config.value.card3dEffectsEnabled)
                LaunchedEffect(popoutDark, popoutFullscreen) {
                    val caption = if (popoutDark) {
                        com.liverec.desktop.ui.theme.DarkAppColors.sidebarBackground
                    } else {
                        com.liverec.desktop.ui.theme.LightAppColors.sidebarBackground
                    }
                    com.liverec.desktop.ui.WindowsWindowTheme.apply(
                        window = window,
                        isDark = popoutDark,
                        captionColor = caption,
                        roundedCorners = !popoutFullscreen,
                    )
                }
                LiveRecDesktopTheme(isDark = popoutDark, language = currentLanguage) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        com.liverec.desktop.ui.components.LocalCard3dEffectsEnabled provides popoutCard3d,
                        com.liverec.desktop.ui.screens.LocalMultiViewHotkeyStatuses provides hotkeyManager.statuses,
                    ) {
                        com.liverec.desktop.ui.screens.MultiViewScreen(
                            isPopoutWindow = true,
                            hostVisible = !popoutState.isMinimized,
                            isFullscreen = popoutFullscreen,
                            onToggleFullscreen = { setPopoutFullscreen(!popoutFullscreen) },
                            onDockToMain = {
                                com.liverec.desktop.multiview.MultiViewController.requestDockToMain()
                                com.liverec.desktop.ui.onNavRequested?.invoke(com.liverec.desktop.ui.NavItem.MULTIVIEW)
                                activateMainWindow()
                            },
                            onRequestPlay = { req ->
                                com.liverec.desktop.ui.onOpenPlaybackRequested?.invoke(req)
                                activateMainWindow()
                            },
                            onOpenEditor = { projectId ->
                                com.liverec.desktop.ui.onOpenEditorProjectRequested?.invoke(projectId)
                                activateMainWindow()
                            },
                        )
                    }
                }
            }
        }

        // 极简悬浮画中画（PiP）窗口：始终置顶、无边框、保持 D3D11 60fps 硬件加速并通过 Win32 分层属性零开销调透/穿透
        val multiViewPipMeta by remember {
            com.liverec.desktop.multiview.MultiViewController.state
                .map {
                    listOf(
                        it.pipMode,
                        it.pipClickThrough,
                        it.pipOpacity,
                        it.pipWidthDp,
                        it.pipHeightDp,
                        it.pipX,
                        it.pipY,
                    )
                }
                .distinctUntilChanged()
        }.collectAsState(initial = listOf(false, false, 0.94f, 440, 260, null, null))
        val multiViewPipMode = multiViewPipMeta[0] as Boolean
        val multiViewPipClickThrough = multiViewPipMeta[1] as Boolean
        val multiViewPipOpacity = multiViewPipMeta[2] as Float
        val pipSavedW = multiViewPipMeta[3] as Int
        val pipSavedH = multiViewPipMeta[4] as Int
        val pipSavedX = multiViewPipMeta[5] as Int?
        val pipSavedY = multiViewPipMeta[6] as Int?
        if (multiViewPipMode && !isExiting) {
            val initialPipPos = remember {
                val sx = pipSavedX
                val sy = pipSavedY
                if (sx != null && sy != null) {
                    val screens = runCatching {
                        java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map {
                            it.defaultConfiguration.bounds
                        }
                    }.getOrDefault(emptyList())
                    val visibleOnAnyScreen = screens.any { b ->
                        sx + pipSavedW > b.x + 80 &&
                            sx < b.x + b.width - 80 &&
                            sy >= b.y - 12 &&
                            sy < b.y + b.height - 60
                    }
                    if (visibleOnAnyScreen) {
                        WindowPosition(
                            x = androidx.compose.ui.unit.Dp(sx.toFloat()),
                            y = androidx.compose.ui.unit.Dp(sy.toFloat()),
                        )
                    } else {
                        WindowPosition.Aligned(androidx.compose.ui.Alignment.BottomEnd)
                    }
                } else {
                    WindowPosition.Aligned(androidx.compose.ui.Alignment.BottomEnd)
                }
            }
            val pipState = rememberWindowState(
                width = androidx.compose.ui.unit.Dp(pipSavedW.toFloat()),
                height = androidx.compose.ui.unit.Dp(pipSavedH.toFloat()),
                position = initialPipPos,
            )
            var pipWindowRef by remember { mutableStateOf<java.awt.Window?>(null) }
            LaunchedEffect(pipState.size, pipState.position, pipState.isMinimized) {
                if (!pipState.isMinimized &&
                    pipState.size.width != androidx.compose.ui.unit.Dp.Unspecified &&
                    pipState.size.height != androidx.compose.ui.unit.Dp.Unspecified
                ) {
                    kotlinx.coroutines.delay(500L)
                    val win = pipWindowRef
                    val extState = (win as? java.awt.Frame)?.extendedState ?: 0
                    val isIconifiedNow = (extState and java.awt.Frame.ICONIFIED) != 0
                    if (win != null &&
                        win.isShowing &&
                        !pipState.isMinimized &&
                        !isIconifiedNow &&
                        win.x > -16_000 &&
                        win.y > -16_000
                    ) {
                        com.liverec.desktop.multiview.MultiViewController.savePipBounds(
                            x = win.x,
                            y = win.y,
                            widthDp = win.width,
                            heightDp = win.height,
                        )
                    }
                }
            }
            Window(
                onCloseRequest = { com.liverec.desktop.multiview.MultiViewController.setPipMode(false) },
                state = pipState,
                undecorated = true,
                transparent = false,
                alwaysOnTop = true,
                title = I18nCatalog.tr(currentLanguage, "西瓜录制 · 画中画监控室"),
                icon = appIconPainter,
            ) {
                LaunchedEffect(window) {
                    window.minimumSize = java.awt.Dimension(280, 160)
                    (window as? androidx.compose.ui.awt.ComposeWindow)?.undecoratedResizerThickness = androidx.compose.ui.unit.Dp(0f)
                    if (pipState.position is WindowPosition.Aligned) {
                        androidx.compose.runtime.withFrameNanos { }
                        if (pipState.position is WindowPosition.Aligned && window.isShowing) {
                            pipState.position = WindowPosition(
                                x = androidx.compose.ui.unit.Dp(window.x.toFloat()),
                                y = androidx.compose.ui.unit.Dp(window.y.toFloat()),
                            )
                        }
                    }
                }
                DisposableEffect(window) {
                    multiViewPipWindowRef = window
                    pipWindowRef = window
                    onDispose {
                        if (multiViewPipWindowRef === window) multiViewPipWindowRef = null
                        if (pipWindowRef === window) pipWindowRef = null
                    }
                }
                val pipDark = themeMode != "light"
                LaunchedEffect(window, pipDark, multiViewPipOpacity, multiViewPipClickThrough) {
                    if (!window.isDisplayable) {
                        androidx.compose.runtime.withFrameNanos { }
                    }
                    // 先设穿透标志再立即应用 LWA_ALPHA，确保新增 WS_EX_LAYERED 后窗口永不意外全透明
                    com.liverec.desktop.ui.components.WindowsNativeWindowOps.setWindowClickThrough(window, multiViewPipClickThrough)
                    com.liverec.desktop.ui.components.WindowsNativeWindowOps.setWindowOpacity(window, multiViewPipOpacity)
                    val caption = if (pipDark) {
                        com.liverec.desktop.ui.theme.DarkAppColors.sidebarBackground
                    } else {
                        com.liverec.desktop.ui.theme.LightAppColors.sidebarBackground
                    }
                    com.liverec.desktop.ui.WindowsWindowTheme.apply(
                        window = window,
                        isDark = pipDark,
                        captionColor = caption,
                        roundedCorners = true,
                    )
                }
                LiveRecDesktopTheme(isDark = pipDark, language = currentLanguage) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        com.liverec.desktop.ui.components.LocalWindowDragScope provides this,
                        com.liverec.desktop.ui.screens.LocalMultiViewHotkeyStatuses provides hotkeyManager.statuses,
                    ) {
                        com.liverec.desktop.ui.screens.MultiViewScreen(
                            isPopoutWindow = true,
                            isPipWindow = true,
                            hostVisible = !pipState.isMinimized,
                            isFullscreen = false,
                            onToggleFullscreen = null,
                            onDockToMain = {
                                com.liverec.desktop.multiview.MultiViewController.requestDockToMain()
                                com.liverec.desktop.ui.onNavRequested?.invoke(com.liverec.desktop.ui.NavItem.MULTIVIEW)
                                activateMainWindow()
                            },
                            onRequestPlay = { req ->
                                com.liverec.desktop.ui.onOpenPlaybackRequested?.invoke(req)
                                activateMainWindow()
                            },
                            onOpenEditor = { projectId ->
                                com.liverec.desktop.ui.onOpenEditorProjectRequested?.invoke(projectId)
                                if (!com.liverec.desktop.ui.editing.ClipEditorWindowController.state.value.poppedOut) {
                                    activateMainWindow()
                                }
                            },
                        )
                    }
                }
            }
        }

        // 剪辑工作台独立弹出窗口（无边框单顶栏，支持双屏工作与主窗无缝召回）
        com.liverec.desktop.ui.editing.ClipEditorPopoutWindow(
            applicationScope = this,
            isExiting = isExiting,
            themeMode = themeMode,
            currentLanguage = currentLanguage,
            appIconPainter = appIconPainter,
            onWindowRefChanged = { editorPopoutWindowRef = it },
            onActivateMainWindow = activateMainWindow,
            onNavigateMainTab = navigateToMainTab,
        )
    }
}

@Composable
internal fun StartupUpdateDialog(
    updateInfo: RemoteUpdateInfo?,
    themeMode: String,
    language: AppLanguage = AppLanguage.ZH_CN,
    onDismiss: () -> Unit,
) {
    if (updateInfo == null) return
    // The startup notice is a sibling of MainWindow, not inside its theme.
    LiveRecDesktopTheme(isDark = themeMode != "light", language = language) {
        UpdateDialog(updateInfo, onDismiss)
    }
}

/**
 * 本地回环 IPC 服务端：主进程监听唤醒指令
 */
private fun startIpcServer() {
    Thread({
        try {
            val server = java.net.ServerSocket(ipcPort(), 1, java.net.InetAddress.getByName("127.0.0.1"))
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
                                    val normalizedRoom = runCatching {
                                        kotlinx.coroutines.runBlocking {
                                            kotlinx.coroutines.withTimeoutOrNull(5_000L) {
                                                com.liverec.desktop.platform.Platforms.get(plat).normalizeRoomId(room)
                                            }
                                        }
                                    }.getOrNull()?.takeIf { it.isNotBlank() } ?: room
                                    val saved = runCatching { MonitorHost.store.find(plat, normalizedRoom) }.getOrNull()
                                    val started = RecordingController.start(
                                        platform = plat,
                                        roomInput = normalizedRoom,
                                        key = "${plat.key}:$normalizedRoom",
                                        streamerId = saved?.id,
                                        displayName = saved?.label,
                                        quality = saved?.quality ?: QUALITY_AUTO,
                                        perRoomSegmentMinutes = saved?.segmentMinutes ?: SEGMENT_INHERIT,
                                        perRoomRecordDanmaku = saved?.recordDanmaku ?: DANMAKU_INHERIT,
                                        overrides = saved?.let { RoomOverrides.of(it) } ?: RoomOverrides(),
                                    )
                                    if (started && saved != null) {
                                        runCatching { MonitorHost.cancelSkipCurrentLive(saved.id, triggerCheck = false) }
                                    }
                                    s.getOutputStream().write("OK START_RECORD ${plat.key} $normalizedRoom\n".toByteArray())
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
        java.net.Socket("127.0.0.1", ipcPort()).use { s ->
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
private fun acquireSingleInstanceLock(wakeExisting: Boolean = true): Boolean {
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
            if (wakeExisting) {
                // 尝试唤醒已在后台驻留运行的实例
                val woke = sendWakeSignal()
                if (woke) {
                    System.out.println("检测到西瓜录制已在运行中，已成功唤醒主窗口至前台。")
                } else {
                    System.err.println("西瓜录制 MeloCap 进程已在运行，请检查系统托盘或任务管理器。")
                }
            }
            false
        }
    } catch (failure: Exception) {
        runCatching { raf?.close() }
        AppLog.e(TAG, "无法取得单实例锁，已停止启动以保护现有配置", failure)
        false
    }
}

/**
 * 西瓜录制官方应用图标（与手机版 ic_launcher_foreground.xml 100% 对齐）。
 */
private fun createAppIconPainter(): androidx.compose.ui.graphics.painter.Painter =
    com.liverec.desktop.ui.components.WatermelonIcon.asPainter()
