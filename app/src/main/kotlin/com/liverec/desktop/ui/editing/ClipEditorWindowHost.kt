package com.liverec.desktop.ui.editing

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.liverec.desktop.data.ClipEditorLayoutPrefs
import com.liverec.desktop.monitor.MonitorHost
import com.liverec.desktop.ui.WindowsWindowTheme
import com.liverec.desktop.ui.components.DesktopDropOverlay
import com.liverec.desktop.ui.components.InstallWindowDropTarget
import com.liverec.desktop.ui.components.LocalCard3dEffectsEnabled
import com.liverec.desktop.ui.components.LocalModalBlurTracker
import com.liverec.desktop.ui.components.LocalWindowChromeActions
import com.liverec.desktop.ui.components.LocalWindowDragScope
import com.liverec.desktop.ui.components.ModalBlurTracker
import com.liverec.desktop.ui.components.WindowChromeActions
import com.liverec.desktop.ui.components.WindowEdgeResizeHandles
import com.liverec.desktop.ui.components.WindowResizeFreezeHost
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.screens.ClipEditorScreen
import com.liverec.desktop.ui.screens.EditorUndoSnapshot
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.DarkAppColors
import com.liverec.desktop.ui.theme.LightAppColors
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.awt.Dimension
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.awt.Window
import java.io.File
import javax.swing.SwingUtilities

/**
 * 剪辑工作台承载形态：严格互斥，切窗经过 [TRANSFERRING] 中转态确保旧 [PreviewPlayer] 完全释放后再挂载新窗口，
 * 彻底杜绝双声道叠音和草稿并发写盘覆盖。
 */
enum class ClipEditorHostMode {
    NONE,
    MAIN,
    POPOUT,
    TRANSFERRING,
}

data class ClipEditorWindowState(
    val projectId: String? = null,
    val hostMode: ClipEditorHostMode = ClipEditorHostMode.NONE,
    val alwaysOnTop: Boolean = false,
    val popoutWidthDp: Int = ClipEditorLayoutPrefs.DEFAULT_POPOUT_WIDTH_DP,
    val popoutHeightDp: Int = ClipEditorLayoutPrefs.DEFAULT_POPOUT_HEIGHT_DP,
    val popoutX: Int? = null,
    val popoutY: Int? = null,
) {
    val poppedOut: Boolean get() = hostMode == ClipEditorHostMode.POPOUT && projectId != null
    val activeInMain: Boolean get() = hostMode == ClipEditorHostMode.MAIN && projectId != null
    val isTransferring: Boolean get() = hostMode == ClipEditorHostMode.TRANSFERRING && projectId != null
}

/** 切窗瞬间的纯内存态一次性交接：无缝保留播放头毫秒、缩放比例、选中态与撤销历史。 */
internal data class TransientEditorHandoff(
    val projectId: String,
    val playheadMs: Long,
    val pxPerSecond: Float,
    val selectedIndex: Int,
    val selectedIds: Set<String>,
    val leftPanelMode: EditorLeftPanelMode,
    val activeInspectorTab: InspectorTab,
    val undoItems: List<EditorUndoSnapshot>,
    val redoItems: List<EditorUndoSnapshot>,
)

data class ClipEditorWindowActions(
    val isPopoutWindow: Boolean,
    val canPopout: Boolean,
    val alwaysOnTop: Boolean = false,
    val onTogglePopout: () -> Unit = {},
    val onToggleAlwaysOnTop: (() -> Unit)? = null,
)

val LocalClipEditorWindowActions = staticCompositionLocalOf<ClipEditorWindowActions?> { null }

/**
 * 剪辑工作台独立弹出窗口控制器（与 `MultiViewController` 同构，支持主窗 ↔ 独立无边框窗口无缝切换）。
 */
object ClipEditorWindowController {
    private val lock = Any()
    private val _state = MutableStateFlow(ClipEditorWindowState())
    val state: StateFlow<ClipEditorWindowState> = _state.asStateFlow()

    private var flushHookToken: Any? = null
    private var flushHookProjectId: String? = null
    private var flushHook: (() -> Unit)? = null
    private var pendingHandoff: TransientEditorHandoff? = null
    private var transferSeq: Long = 0L

    private var pendingTransferComplete: (() -> Unit)? = null

    /** 测试时可替换为同步派发，避免依赖 Swing EDT。 */
    @Volatile
    internal var transferScheduler: ((() -> Unit) -> Unit) = { block ->
        val fired = java.util.concurrent.atomic.AtomicBoolean(false)
        val completeOnce = {
            if (fired.compareAndSet(false, true)) {
                synchronized(lock) { pendingTransferComplete = null }
                block()
            }
        }
        synchronized(lock) { pendingTransferComplete = completeOnce }
        val fallback = javax.swing.Timer(64) { completeOnce() }.apply { isRepeats = false }
        fallback.start()
    }

    /** 持久化钩子：默认写回 MonitorHost.store，单元测试中可替换为空实现。 */
    @Volatile
    internal var persistPrefsHook: ((ClipEditorLayoutPrefs.() -> ClipEditorLayoutPrefs) -> Unit) = { transform ->
        runCatching {
            MonitorHost.store.updateConfig { cfg ->
                cfg.copy(clipEditorLayout = cfg.clipEditorLayout.transform().sanitized())
            }
        }
    }

    fun syncFromConfig(prefs: ClipEditorLayoutPrefs) {
        val clean = prefs.sanitized()
        _state.update {
            it.copy(
                alwaysOnTop = clean.popoutAlwaysOnTop,
                popoutWidthDp = clean.popoutWidthDp,
                popoutHeightDp = clean.popoutHeightDp,
                popoutX = clean.popoutX,
                popoutY = clean.popoutY,
            )
        }
    }

    /**
     * 打开指定草稿。若当前已在独立窗口模式且 [preferPopoutIfAlreadyPoppedOut] 为 true，
     * 则直接在独立窗口切换至该草稿（先刷盘再切换）并返回 true 以便唤起独立窗口。
     */
    fun openProject(projectId: String, preferPopoutIfAlreadyPoppedOut: Boolean = true): Boolean {
        val cur = _state.value
        if (cur.projectId == projectId && (cur.poppedOut || cur.activeInMain)) {
            return cur.poppedOut
        }
        val reusePopout = preferPopoutIfAlreadyPoppedOut && cur.poppedOut
        if (cur.projectId != null && cur.projectId != projectId) {
            invokeActiveFlushHook()
        }
        synchronized(lock) {
            pendingHandoff = null
            transferSeq++
        }
        _state.update {
            it.copy(
                projectId = projectId,
                hostMode = if (reusePopout) ClipEditorHostMode.POPOUT else ClipEditorHostMode.MAIN,
            )
        }
        return reusePopout
    }

    fun popOut(projectId: String? = null, onReady: (() -> Unit)? = null) {
        val targetId = projectId ?: _state.value.projectId ?: return
        val cur = _state.value
        if (cur.poppedOut && cur.projectId == targetId) {
            onReady?.invoke()
            return
        }
        transitionHost(targetId, ClipEditorHostMode.POPOUT, onReady)
    }

    fun dockToMain(onReady: (() -> Unit)? = null) {
        val targetId = _state.value.projectId ?: return
        if (_state.value.activeInMain) {
            onReady?.invoke()
            return
        }
        transitionHost(targetId, ClipEditorHostMode.MAIN, onReady)
    }

    fun closeProject() {
        invokeActiveFlushHook()
        synchronized(lock) {
            pendingHandoff = null
            transferSeq++
        }
        _state.update {
            it.copy(projectId = null, hostMode = ClipEditorHostMode.NONE)
        }
    }

    fun setAlwaysOnTop(enabled: Boolean) {
        _state.update { it.copy(alwaysOnTop = enabled) }
        persistPrefsHook { copy(popoutAlwaysOnTop = enabled) }
    }

    fun savePopoutBounds(x: Int, y: Int, widthDp: Int, heightDp: Int) {
        val w = widthDp.coerceIn(ClipEditorLayoutPrefs.MIN_POPOUT_WIDTH_DP, ClipEditorLayoutPrefs.MAX_POPOUT_WIDTH_DP)
        val h = heightDp.coerceIn(ClipEditorLayoutPrefs.MIN_POPOUT_HEIGHT_DP, ClipEditorLayoutPrefs.MAX_POPOUT_HEIGHT_DP)
        _state.update {
            it.copy(popoutX = x, popoutY = y, popoutWidthDp = w, popoutHeightDp = h)
        }
        persistPrefsHook {
            copy(popoutX = x, popoutY = y, popoutWidthDp = w, popoutHeightDp = h)
        }
    }

    internal fun registerFlushHook(projectId: String, hook: () -> Unit): Any {
        val token = Any()
        synchronized(lock) {
            flushHookToken = token
            flushHookProjectId = projectId
            flushHook = hook
        }
        return token
    }

    internal fun unregisterFlushHook(token: Any) {
        synchronized(lock) {
            if (flushHookToken === token) {
                flushHookToken = null
                flushHookProjectId = null
                flushHook = null
            }
        }
    }

    /** 旧宿主 `DisposableEffect.onDispose` 完成清理后立刻通知切换器挂载新宿主，消除双窗口重叠与无效等待。 */
    internal fun notifyHostDisposed(projectId: String) {
        val pending = synchronized(lock) {
            val cur = _state.value
            if (cur.hostMode == ClipEditorHostMode.TRANSFERRING && cur.projectId == projectId) {
                pendingTransferComplete
            } else {
                null
            }
        }
        if (pending != null) {
            SwingUtilities.invokeLater { pending() }
        }
    }

    internal fun stashHandoff(handoff: TransientEditorHandoff) {
        synchronized(lock) {
            pendingHandoff = handoff
        }
    }

    internal fun consumeHandoff(projectId: String): TransientEditorHandoff? = synchronized(lock) {
        val current = pendingHandoff
        if (current != null && current.projectId == projectId) {
            pendingHandoff = null
            current
        } else {
            null
        }
    }

    private fun invokeActiveFlushHook() {
        val hook = synchronized(lock) { flushHook }
        if (hook != null) {
            runCatching { hook() }
        }
    }

    private fun transitionHost(
        targetProjectId: String,
        targetMode: ClipEditorHostMode,
        onReady: (() -> Unit)?,
    ) {
        invokeActiveFlushHook()
        val seq = synchronized(lock) { ++transferSeq }
        _state.update {
            it.copy(projectId = targetProjectId, hostMode = ClipEditorHostMode.TRANSFERRING)
        }
        transferScheduler {
            val shouldApply = synchronized(lock) { seq == transferSeq }
            if (!shouldApply) return@transferScheduler
            _state.update { cur ->
                if (cur.projectId == targetProjectId && cur.hostMode == ClipEditorHostMode.TRANSFERRING) {
                    cur.copy(hostMode = targetMode)
                } else {
                    cur
                }
            }
            onReady?.invoke()
        }
    }

    internal fun resetForTest() {
        synchronized(lock) {
            flushHookToken = null
            flushHookProjectId = null
            flushHook = null
            pendingHandoff = null
            pendingTransferComplete = null
            transferSeq++
        }
        _state.value = ClipEditorWindowState()
    }
}

/**
 * 独立剪辑弹出窗口（无边框单顶栏，直接复用 [ClipEditorScreen] 顶部 45dp 拖拽栏，支持双屏工作与拖放素材）。
 */
@Composable
fun ClipEditorPopoutWindow(
    applicationScope: ApplicationScope,
    isExiting: Boolean,
    themeMode: String,
    currentLanguage: AppLanguage,
    appIconPainter: Painter,
    onWindowRefChanged: (Frame?) -> Unit,
    onActivateMainWindow: () -> Unit,
    onNavigateMainTab: (com.liverec.desktop.ui.NavItem) -> Unit,
) {
    val editorState by ClipEditorWindowController.state.collectAsState()
    val projectId = editorState.projectId
    if (!editorState.poppedOut || projectId == null || isExiting) return

    val initialPos = remember {
        val sx = editorState.popoutX
        val sy = editorState.popoutY
        val sw = editorState.popoutWidthDp
        if (sx != null && sy != null) {
            val screens = runCatching {
                GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map {
                    it.defaultConfiguration.bounds
                }
            }.getOrDefault(emptyList())
            val visibleOnAnyScreen = screens.any { b ->
                sx + sw > b.x + 80 &&
                    sx < b.x + b.width - 80 &&
                    sy >= b.y - 12 &&
                    sy < b.y + b.height - 60
            }
            if (visibleOnAnyScreen) {
                WindowPosition(x = Dp(sx.toFloat()), y = Dp(sy.toFloat()))
            } else {
                WindowPosition.Aligned(Alignment.Center)
            }
        } else {
            WindowPosition.Aligned(Alignment.Center)
        }
    }

    val popoutWindowState = rememberWindowState(
        width = Dp(editorState.popoutWidthDp.toFloat()),
        height = Dp(editorState.popoutHeightDp.toFloat()),
        position = initialPos,
    )
    var awtWindowRef by remember { mutableStateOf<Window?>(null) }
    var editorDropHandler by remember { mutableStateOf<((List<File>) -> Unit)?>(null) }
    var isDraggingExternal by remember { mutableStateOf(false) }

    val latestActivateMain by rememberUpdatedState(onActivateMainWindow)
    val latestNavigateMain by rememberUpdatedState(onNavigateMainTab)
    val latestOnWindowRefChanged by rememberUpdatedState(onWindowRefChanged)

    LaunchedEffect(
        popoutWindowState.size,
        popoutWindowState.position,
        popoutWindowState.placement,
        popoutWindowState.isMinimized,
    ) {
        if (popoutWindowState.placement == WindowPlacement.Floating &&
            !popoutWindowState.isMinimized &&
            popoutWindowState.size.width != Dp.Unspecified &&
            popoutWindowState.size.height != Dp.Unspecified
        ) {
            delay(500L)
            val win = awtWindowRef
            val extState = (win as? Frame)?.extendedState ?: 0
            val isIconifiedNow = (extState and Frame.ICONIFIED) != 0
            if (win != null &&
                win.isShowing &&
                popoutWindowState.placement == WindowPlacement.Floating &&
                !popoutWindowState.isMinimized &&
                !isIconifiedNow &&
                win.x > -16_000 &&
                win.y > -16_000
            ) {
                ClipEditorWindowController.savePopoutBounds(
                    x = win.x,
                    y = win.y,
                    widthDp = win.width,
                    heightDp = win.height,
                )
            }
        }
    }

    val dockBackAction: () -> Unit = {
        ClipEditorWindowController.dockToMain {
            latestNavigateMain(com.liverec.desktop.ui.NavItem.EDITING)
            latestActivateMain()
        }
    }

    with(applicationScope) {
    Window(
        onCloseRequest = dockBackAction,
        state = popoutWindowState,
        undecorated = true,
        transparent = false,
        alwaysOnTop = editorState.alwaysOnTop,
        title = I18nCatalog.tr(currentLanguage, "西瓜录制 · 剪辑工作台"),
        icon = appIconPainter,
    ) {
        LaunchedEffect(window) {
            window.minimumSize = Dimension(
                ClipEditorLayoutPrefs.MIN_POPOUT_WIDTH_DP,
                ClipEditorLayoutPrefs.MIN_POPOUT_HEIGHT_DP,
            )
            (window as? ComposeWindow)?.undecoratedResizerThickness = Dp(0f)
            if (popoutWindowState.position is WindowPosition.Aligned) {
                withFrameNanos { }
                if (popoutWindowState.position is WindowPosition.Aligned && window.isShowing) {
                    popoutWindowState.position = WindowPosition(
                        x = Dp(window.x.toFloat()),
                        y = Dp(window.y.toFloat()),
                    )
                }
            }
        }

        DisposableEffect(window) {
            awtWindowRef = window
            latestOnWindowRefChanged(window)
            onDispose {
                if (awtWindowRef === window) awtWindowRef = null
                latestOnWindowRefChanged(null)
            }
        }

        val isDark = themeMode != "light"
        val card3d by remember {
            MonitorHost.config.map { it.card3dEffectsEnabled }.distinctUntilChanged()
        }.collectAsState(initial = MonitorHost.config.value.card3dEffectsEnabled)

        LaunchedEffect(window, isDark) {
            val caption = if (isDark) DarkAppColors.sidebarBackground else LightAppColors.sidebarBackground
            WindowsWindowTheme.apply(
                window = window,
                isDark = isDark,
                captionColor = caption,
                roundedCorners = true,
            )
        }

        InstallWindowDropTarget(
            window = window,
            onDragActiveChanged = { isDraggingExternal = it },
            onDropPayload = { payload ->
                if (payload.files.isNotEmpty()) {
                    editorDropHandler?.invoke(payload.files)
                }
            },
        )

        val modalBlurTracker = remember { ModalBlurTracker() }
        val chromeActions = remember(popoutWindowState, popoutWindowState.placement, window) {
            WindowChromeActions(
                isMaximized = popoutWindowState.placement == WindowPlacement.Maximized,
                onMinimize = { popoutWindowState.isMinimized = true },
                onToggleMaximize = {
                    popoutWindowState.placement = if (popoutWindowState.placement == WindowPlacement.Maximized) {
                        WindowPlacement.Floating
                    } else {
                        WindowPlacement.Maximized
                    }
                },
                onClose = dockBackAction,
                minimizeToTrayOnClose = false,
                onRestoreToBounds = { bounds ->
                    popoutWindowState.placement = WindowPlacement.Floating
                    popoutWindowState.size = DpSize(bounds.width.dp, bounds.height.dp)
                    popoutWindowState.position = WindowPosition(bounds.x.dp, bounds.y.dp)
                    (window as? ComposeWindow)?.placement = WindowPlacement.Floating
                    window.setBounds(bounds.x, bounds.y, bounds.width, bounds.height)
                },
            )
        }

        val editorWindowActions = remember(editorState.alwaysOnTop) {
            ClipEditorWindowActions(
                isPopoutWindow = true,
                canPopout = true,
                alwaysOnTop = editorState.alwaysOnTop,
                onTogglePopout = dockBackAction,
                onToggleAlwaysOnTop = {
                    ClipEditorWindowController.setAlwaysOnTop(!ClipEditorWindowController.state.value.alwaysOnTop)
                },
            )
        }

        LiveRecDesktopTheme(isDark = isDark, language = currentLanguage) {
            val strings = LocalAppStrings.current
            CompositionLocalProvider(
                LocalModalBlurTracker provides modalBlurTracker,
                LocalWindowDragScope provides this,
                LocalWindowChromeActions provides chromeActions,
                LocalClipEditorWindowActions provides editorWindowActions,
                LocalCard3dEffectsEnabled provides card3d,
            ) {
                val isFloating = popoutWindowState.placement == WindowPlacement.Floating
                val frameModifier = if (isFloating) {
                    Modifier.fillMaxSize().border(0.8.dp, AppleColors.HairlineBorderLight.copy(alpha = 0.72f))
                } else {
                    Modifier.fillMaxSize()
                }
                Box(modifier = frameModifier) {
                    WindowResizeFreezeHost(modifier = Modifier.fillMaxSize()) {
                        ClipEditorScreen(
                            projectId = projectId,
                            onBack = {
                                ClipEditorWindowController.closeProject()
                                latestNavigateMain(com.liverec.desktop.ui.NavItem.EDITING)
                                latestActivateMain()
                            },
                            onNavigateToExports = {
                                ClipEditorWindowController.closeProject()
                                latestNavigateMain(com.liverec.desktop.ui.NavItem.EXPORT)
                                latestActivateMain()
                            },
                            onRegisterDropHandler = { handler -> editorDropHandler = handler },
                        )
                    }
                    if (isFloating) {
                        WindowEdgeResizeHandles(window = window, enabled = true)
                    }
                    DesktopDropOverlay(
                        visible = isDraggingExternal,
                        title = strings.dropTitleEditor,
                        subtitle = strings.dropSubtitleEditor,
                        hints = strings.dropHintsEditor,
                    )
                }
            }
        }
    }
    }
}
