package com.liverec.desktop.ui.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.Assert.*
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import com.liverec.desktop.ui.forEachTypographyAppearance
import com.liverec.desktop.ui.player.PlayerIconButton
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import com.liverec.desktop.ui.typographyCaptureName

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
    fun `文本输入中 Esc 仍然能退出`() {
        assertEquals(EditorShortcut.BACK, EditorShortcut.resolve("Escape", ctrl = false, shift = false, textEditing = true))
    }

    @Test
    fun `无关按键不产生命令`() {
        assertNull(EditorShortcut.resolve("Q", ctrl = false, shift = false, textEditing = false))
        assertNull(EditorShortcut.resolve("Enter", ctrl = false, shift = false, textEditing = false))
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
}
