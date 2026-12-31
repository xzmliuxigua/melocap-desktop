package com.liverec.desktop.ui.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.Assert.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.editing.ClipRange
import com.liverec.desktop.editing.ClipSegment
import com.liverec.desktop.editing.ClipSource
import com.liverec.desktop.ui.TypographyScene
import com.liverec.desktop.ui.components.DesktopGhostButton
import com.liverec.desktop.ui.components.DesktopPrimaryButton
import com.liverec.desktop.ui.components.DesktopSecondaryButton
import com.liverec.desktop.ui.forEachTypographyAppearance
import com.liverec.desktop.ui.player.PlayerIconButton
import com.liverec.desktop.ui.screens.editorRootKeyShortcuts
import com.liverec.desktop.ui.theme.EditorColors
import com.liverec.desktop.ui.theme.EditorTheme
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import com.liverec.desktop.ui.typographyCaptureName
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.io.File
import java.nio.file.Files
import javax.swing.SwingUtilities

/**
 * 键盘命令解析。
 *
 * 回归自：剪辑工作台里按空格，播放没有响应，反而把选中片段删了。
 * 根因是 Compose 的 `clickable` 在获得焦点后把 **Spacebar / Enter / NumPadEnter**
 * 都当成「激活」（`Clickable_skikoKt.isPress`），而工具栏的删除按钮正好在焦点链上。
 */
class EditorShortcutsTest {

    @Test
    fun `空格是播放暂停`() {
        assertEquals(
            EditorShortcut.TOGGLE_PLAY,
            EditorShortcut.resolve("Spacebar", ctrl = false, shift = false, textEditing = false),
        )
    }

    @Test
    fun `空格绝不会被解析成删除`() {
        val shortcut = EditorShortcut.resolve("Spacebar", ctrl = false, shift = false, textEditing = false)
        assert(shortcut != EditorShortcut.DELETE) { "空格不能变成删除" }
    }

    @Test
    fun `Delete 与 Backspace 都删片段`() {
        assertEquals(EditorShortcut.DELETE, EditorShortcut.resolve("Delete", false, false, false))
        assertEquals(EditorShortcut.DELETE, EditorShortcut.resolve("Backspace", false, false, false))
    }

    @Test
    fun `S 分割 左右方向键微调`() {
        assertEquals(EditorShortcut.SPLIT, EditorShortcut.resolve("S", false, false, false))
        assertEquals(EditorShortcut.NUDGE_LEFT, EditorShortcut.resolve("DirectionLeft", false, false, false))
        assertEquals(EditorShortcut.NUDGE_RIGHT, EditorShortcut.resolve("DirectionRight", false, false, false))
    }

    @Test
    fun `Ctrl+Z 撤销 Shift 加上是重做`() {
        assertEquals(EditorShortcut.UNDO, EditorShortcut.resolve("Z", ctrl = true, shift = false, textEditing = false))
        assertEquals(EditorShortcut.REDO, EditorShortcut.resolve("Z", ctrl = true, shift = true, textEditing = false))
        assertEquals(EditorShortcut.REDO, EditorShortcut.resolve("Y", ctrl = true, shift = false, textEditing = false))
    }

    @Test
    fun `没有 Ctrl 的 Z 不是撤销`() {
        assertNull(EditorShortcut.resolve("Z", ctrl = false, shift = false, textEditing = false))
    }

    @Test
    fun `文本输入中空格与字母一律不拦截`() {
        // 属性面板里的「图片时长」输入框必须能正常打字
        assertNull(EditorShortcut.resolve("Spacebar", ctrl = false, shift = false, textEditing = true))
        assertNull(EditorShortcut.resolve("S", ctrl = false, shift = false, textEditing = true))
        assertNull(EditorShortcut.resolve("Backspace", ctrl = false, shift = false, textEditing = true))
        assertNull(EditorShortcut.resolve("Z", ctrl = true, shift = false, textEditing = true))
    }

    @Test
    fun `文本输入中 Esc 仅退出输入`() {
        assertEquals(
            EditorShortcut.EXIT_TEXT_EDIT,
            EditorShortcut.resolve("Escape", ctrl = false, shift = false, textEditing = true),
        )
    }

    @Test
    fun `无关按键不产生命令`() {
        assertNull(EditorShortcut.resolve("U", ctrl = false, shift = false, textEditing = false))
        assertNull(EditorShortcut.resolve("Enter", ctrl = false, shift = false, textEditing = false))
    }

    @Test
    fun `剪映高频快剪与穿梭快捷键完整映射`() {
        assertEquals(EditorShortcut.TRIM_LEFT_TO_PLAYHEAD, EditorShortcut.resolveKey(Key.Q, ctrl = false, shift = false, textEditing = false))
        assertEquals(EditorShortcut.TRIM_RIGHT_TO_PLAYHEAD, EditorShortcut.resolveKey(Key.W, ctrl = false, shift = false, textEditing = false))
        assertEquals(EditorShortcut.SHUTTLE_REVERSE, EditorShortcut.resolveKey(Key.J, ctrl = false, shift = false, textEditing = false))
        assertEquals(EditorShortcut.SHUTTLE_PAUSE, EditorShortcut.resolveKey(Key.K, ctrl = false, shift = false, textEditing = false))
        assertEquals(EditorShortcut.SHUTTLE_FORWARD, EditorShortcut.resolveKey(Key.L, ctrl = false, shift = false, textEditing = false))
        assertEquals(EditorShortcut.SPLIT, EditorShortcut.resolveKey(Key.B, ctrl = true, shift = false, textEditing = false))
        assertEquals(EditorShortcut.DUPLICATE, EditorShortcut.resolveKey(Key.D, ctrl = true, shift = false, textEditing = false))
        assertEquals(EditorShortcut.TOGGLE_DISABLE, EditorShortcut.resolveKey(Key.V, ctrl = false, shift = false, textEditing = false))
        assertEquals(EditorShortcut.TOGGLE_MUTE, EditorShortcut.resolveKey(Key.M, ctrl = false, shift = false, textEditing = false))
        assertEquals(EditorShortcut.JUMP_START, EditorShortcut.resolveKey(Key.MoveHome, ctrl = false, shift = false, textEditing = false))
        assertEquals(EditorShortcut.JUMP_END, EditorShortcut.resolveKey(Key.MoveEnd, ctrl = false, shift = false, textEditing = false))
        assertEquals(EditorShortcut.PREV_SEAM, EditorShortcut.resolveKey(Key.LeftBracket, ctrl = false, shift = false, textEditing = false))
        assertEquals(EditorShortcut.NEXT_SEAM, EditorShortcut.resolveKey(Key.RightBracket, ctrl = false, shift = false, textEditing = false))
        assertEquals(EditorShortcut.PREV_SEAM, EditorShortcut.resolveKey(Key.DirectionUp, ctrl = false, shift = false, textEditing = false))
        assertEquals(EditorShortcut.NEXT_SEAM, EditorShortcut.resolveKey(Key.DirectionDown, ctrl = false, shift = false, textEditing = false))
        assertEquals(EditorShortcut.TOOL_SELECT, EditorShortcut.resolveKey(Key.A, ctrl = false, shift = false, textEditing = false))
        assertEquals(EditorShortcut.TOOL_RAZOR, EditorShortcut.resolveKey(Key.B, ctrl = false, shift = false, textEditing = false))
        assertEquals(EditorShortcut.SELECT_ALL, EditorShortcut.resolveKey(Key.A, ctrl = true, shift = false, textEditing = false))
        assertNull(EditorShortcut.resolveKey(Key.Q, ctrl = true, shift = false, textEditing = false))
        assertNull(EditorShortcut.resolveKey(Key.Q, ctrl = false, shift = false, textEditing = true))
    }

    @Test
    fun `标记与多选磁吸快捷键映射且文本输入与无关 Alt 组合安全拦截`() {
        assertEquals(EditorShortcut.MARK_IN, EditorShortcut.resolveKey(Key.I, ctrl = false, shift = false, alt = false, textEditing = false))
        assertEquals(EditorShortcut.MARK_OUT, EditorShortcut.resolveKey(Key.O, ctrl = false, shift = false, alt = false, textEditing = false))
        assertEquals(EditorShortcut.CLEAR_MARKS, EditorShortcut.resolveKey(Key.X, ctrl = false, shift = false, alt = true, textEditing = false))
        assertEquals(EditorShortcut.SELECT_ALL, EditorShortcut.resolveKey(Key.A, ctrl = true, shift = false, alt = false, textEditing = false))
        assertEquals(EditorShortcut.TOGGLE_MAGNET, EditorShortcut.resolveKey(Key.N, ctrl = false, shift = false, alt = false, textEditing = false))

        // 无关 Alt 组合不应误触发
        assertNull(EditorShortcut.resolveKey(Key.I, ctrl = false, shift = false, alt = true, textEditing = false))
        assertNull(EditorShortcut.resolveKey(Key.O, ctrl = false, shift = false, alt = true, textEditing = false))
        assertNull(EditorShortcut.resolveKey(Key.A, ctrl = true, shift = false, alt = true, textEditing = false))
        assertNull(EditorShortcut.resolveKey(Key.S, ctrl = false, shift = false, alt = true, textEditing = false))
        assertNull(EditorShortcut.resolveKey(Key.X, ctrl = true, shift = false, alt = true, textEditing = false))
        assertNull(EditorShortcut.resolveKey(Key.X, ctrl = false, shift = false, alt = false, textEditing = false))

        // 输入态一律放行输入字符
        assertNull(EditorShortcut.resolveKey(Key.I, ctrl = false, shift = false, alt = false, textEditing = true))
        assertNull(EditorShortcut.resolveKey(Key.O, ctrl = false, shift = false, alt = false, textEditing = true))
        assertNull(EditorShortcut.resolveKey(Key.X, ctrl = false, shift = false, alt = true, textEditing = true))
        assertNull(EditorShortcut.resolveKey(Key.A, ctrl = true, shift = false, alt = false, textEditing = true))
        assertNull(EditorShortcut.resolveKey(Key.N, ctrl = false, shift = false, alt = false, textEditing = true))
    }

    @Test
    fun `Ctrl+S 映射为保存绝不误触发分割`() {
        assertEquals(
            EditorShortcut.SAVE,
            EditorShortcut.resolve("S", ctrl = true, shift = false, textEditing = false),
        )
        assertEquals(
            EditorShortcut.SAVE,
            EditorShortcut.resolve("Key.S", ctrl = true, shift = false, textEditing = false),
        )
        assertNull(EditorShortcut.resolve("S", ctrl = true, shift = false, textEditing = true))
    }

    @Test
    fun `单键命令带 Ctrl 或 Alt 修饰键时绝不误触`() {
        assertNull(EditorShortcut.resolve("Spacebar", ctrl = true, shift = false, textEditing = false))
        assertNull(EditorShortcut.resolve("Spacebar", ctrl = false, shift = false, textEditing = false, alt = true))
        assertNull(EditorShortcut.resolve("S", ctrl = false, shift = false, textEditing = false, alt = true))
        assertNull(EditorShortcut.resolve("Delete", ctrl = true, shift = false, textEditing = false))
        assertNull(EditorShortcut.resolve("Backspace", ctrl = false, shift = false, textEditing = false, alt = true))
        assertNull(EditorShortcut.resolve("DirectionLeft", ctrl = true, shift = false, textEditing = false))
        assertNull(EditorShortcut.resolve("DirectionRight", ctrl = false, shift = false, textEditing = false, alt = true))
    }

    @Test
    fun `Shift加左右方向键为大步进_Ctrl加减零为缩放控制`() {
        assertEquals(
            EditorShortcut.STEP_BACK_LARGE,
            EditorShortcut.resolve("DirectionLeft", ctrl = false, shift = true, textEditing = false),
        )
        assertEquals(
            EditorShortcut.STEP_FORWARD_LARGE,
            EditorShortcut.resolve("DirectionRight", ctrl = false, shift = true, textEditing = false),
        )
        assertEquals(
            EditorShortcut.ZOOM_IN,
            EditorShortcut.resolve("Plus", ctrl = true, shift = false, textEditing = false),
        )
        assertEquals(
            EditorShortcut.ZOOM_IN,
            EditorShortcut.resolve("Equals", ctrl = true, shift = false, textEditing = false),
        )
        assertEquals(
            EditorShortcut.ZOOM_IN,
            EditorShortcut.resolve("Key: =", ctrl = true, shift = true, textEditing = false),
        )
        assertEquals(
            EditorShortcut.ZOOM_OUT,
            EditorShortcut.resolve("Minus", ctrl = true, shift = false, textEditing = false),
        )
        assertEquals(
            EditorShortcut.ZOOM_OUT,
            EditorShortcut.resolve("NumPadSubtract", ctrl = true, shift = false, textEditing = false),
        )
        assertEquals(
            EditorShortcut.ZOOM_RESET,
            EditorShortcut.resolve("Zero", ctrl = true, shift = false, textEditing = false),
        )
        assertEquals(
            EditorShortcut.ZOOM_RESET,
            EditorShortcut.resolve("Key: 0", ctrl = true, shift = false, textEditing = false),
        )
    }

    @Test
    fun `兼容桌面 AWT Key 文本格式`() {
        assertEquals(
            EditorShortcut.TOGGLE_PLAY,
            EditorShortcut.resolve("Key: Space", ctrl = false, shift = false, textEditing = false),
        )
        assertEquals(
            EditorShortcut.NUDGE_LEFT,
            EditorShortcut.resolve("Key: Left", ctrl = false, shift = false, textEditing = false),
        )
        assertEquals(
            EditorShortcut.NUDGE_RIGHT,
            EditorShortcut.resolve("Key: Right", ctrl = false, shift = false, textEditing = false),
        )
        assertEquals(
            EditorShortcut.EXIT_TEXT_EDIT,
            EditorShortcut.resolve("Key: Escape", ctrl = false, shift = false, textEditing = true),
        )
    }

    @Test
    fun `原生 Key 实例在非文本态优先按硬件键值解析`() {
        assertEquals(
            EditorShortcut.TOGGLE_PLAY,
            EditorShortcut.resolveKey(Key.Spacebar, ctrl = false, shift = false, textEditing = false),
        )
        assertNull(EditorShortcut.resolveKey(Key.Spacebar, ctrl = false, shift = false, textEditing = true))
        assertEquals(
            EditorShortcut.SPLIT,
            EditorShortcut.resolveKey(Key.S, ctrl = false, shift = false, textEditing = false),
        )
        assertEquals(
            EditorShortcut.SAVE,
            EditorShortcut.resolveKey(Key.S, ctrl = true, shift = false, textEditing = false),
        )
        assertEquals(
            EditorShortcut.DELETE,
            EditorShortcut.resolveKey(Key.Delete, ctrl = false, shift = false, textEditing = false),
        )
    }

    @Test
    fun `聚焦删除按钮后按空格与单独空格抬起只触发播放暂停绝不误删`() {
        var playToggles = 0
        var deleteClicks = 0
        forEachTypographyAppearance(480, 140, { dark ->
            LiveRecDesktopTheme(dark) {
                val rootFocus = remember { FocusRequester() }
                val deleteFocus = remember { FocusRequester() }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .editorRootKeyShortcuts(
                            enabled = true,
                            textEditing = false,
                            onShortcut = { shortcut ->
                                if (shortcut == EditorShortcut.TOGGLE_PLAY) playToggles++
                            },
                        )
                        .focusRequester(rootFocus)
                        .focusable(),
                ) {
                    DesktopGhostButton(
                        onClick = { deleteClicks++ },
                        danger = true,
                        modifier = Modifier.focusRequester(deleteFocus),
                    ) {
                        Text("删除")
                    }
                    LaunchedEffect(Unit) {
                        deleteFocus.requestFocus()
                    }
                }
            }
        }) { scene, _, _ ->
            val beforePlay = playToggles
            assertTrue(scene.semanticsNodes().any { it.config.getOrNull(SemanticsProperties.Focused) == true })
            // 完整空格按键：KeyDown 触发播放/暂停，KeyUp 也必须被根容器吃掉，不能穿透给获焦删除按钮
            scene.press(Key.Spacebar)
            assertEquals(beforePlay + 1, playToggles)
            assertEquals(0, deleteClicks)

            // 单独遗留的 KeyUp（如弹窗/输入框刚关闭后释放空格）：绝不能触发 clickable 的 onClick
            scene.keyEvent(Key.Spacebar, KeyEventType.KeyUp)
            assertEquals(beforePlay + 1, playToggles)
            assertEquals(0, deleteClicks)
        }
        assertEquals(4, playToggles)
        assertEquals(0, deleteClicks)
    }

    @Test fun `timeline magnet and fit are separate keyboard reachable controls`() {
        var toggles = 0
        var fits = 0
        forEachTypographyAppearance(600, 160, { dark ->
            LiveRecDesktopTheme(dark) {
                var checked by remember { mutableStateOf(true) }
                Row {
                    TimelineToolChip("磁吸", checked, { checked = !checked; toggles++ })
                    TimelineToolChip("适配", false, { fits++ }, action = true)
                }
            }
        }) { scene, dark, scale ->
            assertTrue(scene.semanticsNodes().any { it.config.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.On })
            val before = toggles
            scene.press(Key.Tab)
            scene.press(Key.Enter)
            assertEquals(before + 1, toggles)
            assertTrue(scene.semanticsNodes().any { it.config.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.Off })
            val beforeFit = fits
            scene.press(Key.Tab)
            scene.press(Key.Enter)
            assertEquals(beforeFit + 1, fits)
            scene.capture(typographyCaptureName("timeline-keyboard-controls", dark, scale))
        }
        assertEquals(4, toggles)
        assertEquals(4, fits)
    }

    @Test fun `player icon exposes button identity active state and keyboard activation`() {
        var clicks = 0
        forEachTypographyAppearance(200, 120, { dark ->
            LiveRecDesktopTheme(dark) {
                PlayerIconButton(Icons.Default.PlayArrow, { clicks++ }, active = true, contentDescription = "播放/暂停")
            }
        }) { scene, _, _ ->
            val button = scene.semanticsNodes().single { it.config.getOrNull(SemanticsProperties.Role) == Role.Button }
            assertTrue(button.config[SemanticsProperties.Selected])
            assertEquals(listOf("播放/暂停"), button.config[SemanticsProperties.ContentDescription])
            val before = clicks
            scene.press(Key.Tab)
            assertTrue(scene.semanticsNodes().any { it.config.getOrNull(SemanticsProperties.Focused) == true })
            scene.press(Key.Enter)
            assertEquals(before + 1, clicks)
        }
        assertEquals(4, clicks)
    }

    @Test
    fun `clip editor studio emerald dark workspace renders cleanly without blue bleed`() {
        val cacheDir = Files.createTempDirectory("clip-studio-showcase").toFile()
        try {
            val source1 = ClipSource.session("bili_1/s1")
            val source2 = ClipSource.session("bili_1/s2")
            val segments = listOf(
                ClipSegment.Video("seg-1", source1, ClipRange(0L, 25_000L)),
                ClipSegment.Video("seg-2", source2, ClipRange(0L, 20_000L)),
            )
            val items = listOf(
                MaterialItem(
                    id = materialIdOf(source1),
                    tab = MaterialTab.RECORDING,
                    source = source1,
                    title = "晚安星野 · 歌回录播",
                    subtitle = "11-24 20:00 · 42 分钟",
                    file = File(cacheDir, "s1.flv"),
                    coverFile = null,
                ),
                MaterialItem(
                    id = materialIdOf(source2),
                    tab = MaterialTab.RECORDING,
                    source = source2,
                    title = "晚安星野 · 安可清唱",
                    subtitle = "11-24 21:05 · 18 分钟",
                    file = File(cacheDir, "s2.flv"),
                    coverFile = null,
                ),
            )
            val cache = CoverFrameCache(File(cacheDir, "covers"))
            val previewFrame = createStudioPreviewBitmap()
            val frameFlow = MutableStateFlow<ImageBitmap?>(previewFrame)
            SwingUtilities.invokeAndWait {
                TypographyScene(IntSize(1280, 760), 1f) {
                    EditorTheme {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(EditorColors.Background),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(54.dp)
                                    .background(EditorColors.Panel)
                                    .padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .background(EditorColors.Raised, RoundedCornerShape(8.dp))
                                        .border(0.8.dp, EditorColors.Divider, RoundedCornerShape(8.dp)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = "返回",
                                        tint = EditorColors.TextPrimary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = "星野歌回高光合辑",
                                        color = EditorColors.TextPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = "2 段 · 00:45 · 西瓜暗夜翡翠工作台",
                                        color = EditorColors.TextSecondary,
                                        fontSize = 11.sp,
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                                DesktopSecondaryButton(onClick = {}) {
                                    Text("字幕样式")
                                }
                                Spacer(Modifier.width(8.dp))
                                DesktopPrimaryButton(onClick = {}) {
                                    Text("导出成片")
                                }
                            }
                            Box(Modifier.fillMaxWidth().height(0.8.dp).background(EditorColors.Divider))
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    modifier = Modifier.weight(0.62f).fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    MaterialLibraryPanel(
                                        items = items,
                                        loading = false,
                                        addedIds = setOf(materialIdOf(source1)),
                                        coverCache = cache,
                                        onAdd = {},
                                        onImport = {},
                                        onDrag = { _, _ -> },
                                        onDragEnd = { _, _ -> },
                                        modifier = Modifier.weight(0.28f).fillMaxHeight(),
                                    )
                                    PreviewPanel(
                                        frameFlow = frameFlow,
                                        playing = false,
                                        label = "晚安星野 · 歌回录播",
                                        playheadMs = 12_500L,
                                        totalMs = 45_000L,
                                        hasContent = true,
                                        onTogglePlay = {},
                                        modifier = Modifier.weight(0.42f).fillMaxHeight(),
                                    )
                                    InspectorPanel(
                                        segments = segments,
                                        selectedIndex = 0,
                                        materialLabel = "晚安星野 · 歌回录播",
                                        onJumpTo = {},
                                        onDelete = {},
                                        onStillDurationChange = {},
                                        modifier = Modifier.weight(0.30f).fillMaxHeight(),
                                    )
                                }
                                TimelineView(
                                    segments = segments,
                                    selectedIndex = 0,
                                    playheadMs = 12_500L,
                                    pxPerSecond = 20f,
                                    magnetEnabled = true,
                                    canUndo = true,
                                    canRedo = false,
                                    canSplit = true,
                                    segmentCovers = emptyMap(),
                                    coverCache = cache,
                                    onSelect = {},
                                    onSeek = {},
                                    onScrubStart = {},
                                    onScrubEnd = {},
                                    onMove = { _, _ -> },
                                    onResizeStart = {},
                                    onResize = { _, _, _ -> },
                                    onResizeEnd = {},
                                    onZoomChange = {},
                                    onFit = {},
                                    onToggleMagnet = {},
                                    onSplit = {},
                                    onDelete = {},
                                    onUndo = {},
                                    onRedo = {},
                                    onTrackBounds = {},
                                    danmakuTimestamps = listOf(1_500L, 4_200L, 4_600L, 5_100L, 12_500L, 18_400L, 31_200L, 31_700L),
                                    danmakuCacheKey = "studio-preview",
                                    modifier = Modifier.weight(0.38f).fillMaxWidth(),
                                )
                            }
                        }
                    }
                }.use { scene ->
                    scene.render()
                    val texts = scene.semanticsNodes().flatMap {
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { s -> s.text }
                    }
                    assertTrue("导出成片" in texts)
                    assertTrue("第 1 段" in texts)
                    scene.capture("clip-editor-studio.png")
                }
            }
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    private fun createStudioPreviewBitmap(): ImageBitmap {
        val w = 320
        val h = 180
        val bytes = ByteArray(w * h * 4)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = (y * w + x) * 4
                val nx = x.toFloat() / w
                val ny = y.toFloat() / h
                bytes[idx] = (46 + ((1f - nx) * 52f)).toInt().coerceIn(0, 255).toByte()
                bytes[idx + 1] = (110 + (ny * 65f)).toInt().coerceIn(0, 255).toByte()
                bytes[idx + 2] = (32 + (nx * 44f)).toInt().coerceIn(0, 255).toByte()
                bytes[idx + 3] = 255.toByte()
            }
        }
        val bmp = Bitmap()
        bmp.allocPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
        bmp.installPixels(bytes)
        return bmp.asComposeImageBitmap()
    }
}
