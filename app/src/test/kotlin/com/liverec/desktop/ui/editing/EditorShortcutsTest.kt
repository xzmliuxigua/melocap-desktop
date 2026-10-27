package com.liverec.desktop.ui.editing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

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
}
