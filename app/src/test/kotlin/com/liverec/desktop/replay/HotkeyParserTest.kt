package com.liverec.desktop.replay

import com.liverec.desktop.core.HotkeyParser
import com.liverec.desktop.core.HotkeySpec
import com.liverec.desktop.core.MOD_ALT
import com.liverec.desktop.core.MOD_CONTROL
import com.liverec.desktop.core.MOD_NOREPEAT
import com.liverec.desktop.core.MOD_SHIFT
import com.liverec.desktop.core.MOD_WIN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.awt.event.InputEvent
import java.awt.event.KeyEvent

/** 不实例化 GlobalHotkeyManager，避免解析测试真的占用系统快捷键。 */
class HotkeyParserTest {
    @Test
    fun `标准组合键解析并规范化`() {
        assertEquals(HotkeySpec(MOD_ALT, 0x79, "Alt+F10"), HotkeyParser.parse("Alt+F10"))
        assertEquals(
            HotkeySpec(MOD_CONTROL or MOD_SHIFT, 0x52, "Ctrl+Shift+R"),
            HotkeyParser.parse("ctrl + shift + r"),
        )
        assertEquals(HotkeySpec(0, 0x78, "F9"), HotkeyParser.parse("F9"))
        assertEquals(
            HotkeySpec(MOD_CONTROL or MOD_ALT, 0x61, "Ctrl+Alt+Num1"),
            HotkeyParser.parse("Ctrl+Alt+Num1"),
        )
        assertEquals("Alt+F10", HotkeyParser.parse("f10 + alt")?.displayText)
    }

    @Test
    fun `修饰键别名及主键位置不影响规范顺序`() {
        assertEquals(
            HotkeySpec(MOD_CONTROL or MOD_ALT or MOD_SHIFT or MOD_WIN, 0x52, "Ctrl+Alt+Shift+Win+R"),
            HotkeyParser.parse(" r + MeTa + SHIFT + CONTROL + alt "),
        )
        assertEquals("Ctrl+Win+R", HotkeyParser.parse("win+control+r")?.displayText)
        assertEquals("Ctrl+R", HotkeyParser.parse("Ctrl+Control+R")?.displayText)
    }

    @Test
    fun `全部功能键允许单独使用`() {
        for (number in 1..24) {
            assertEquals(HotkeySpec(0, 0x70 + number - 1, "F$number"), HotkeyParser.parse("f$number"))
        }
        assertEquals(HotkeySpec(0, 0x13, "Pause"), HotkeyParser.parse("Pause"))
        assertEquals(HotkeySpec(0, 0x2C, "PrintScreen"), HotkeyParser.parse("PrtSc"))
        assertEquals("Alt+Pause", HotkeyParser.parse("alt+pause")?.displayText)
        assertEquals("Ctrl+PrintScreen", HotkeyParser.parse("control+printscreen")?.displayText)
    }

    @Test
    fun `字母数字及数字小键盘映射正确`() {
        for (letter in 'A'..'Z') {
            assertEquals(HotkeySpec(MOD_CONTROL, letter.code, "Ctrl+$letter"), HotkeyParser.parse("Ctrl+$letter"))
        }
        for (number in 0..9) {
            assertEquals(HotkeySpec(MOD_ALT, 0x30 + number, "Alt+$number"), HotkeyParser.parse("Alt+$number"))
            assertEquals(HotkeySpec(MOD_ALT, 0x60 + number, "Alt+Num$number"), HotkeyParser.parse("Alt+num$number"))
        }
    }

    @Test
    fun `编辑键及符号别名使用统一显示名`() {
        val cases = listOf(
            Triple("Insert", "Insert", 0x2D), Triple("Ins", "Insert", 0x2D),
            Triple("Delete", "Delete", 0x2E), Triple("Del", "Delete", 0x2E),
            Triple("Home", "Home", 0x24), Triple("End", "End", 0x23),
            Triple("PageUp", "PageUp", 0x21), Triple("PgUp", "PageUp", 0x21),
            Triple("PageDown", "PageDown", 0x22), Triple("PgDn", "PageDown", 0x22),
            Triple("Space", "Space", 0x20),
            Triple("Minus", "Minus", 0xBD), Triple("-", "Minus", 0xBD),
            Triple("Equals", "Equals", 0xBB), Triple("=", "Equals", 0xBB),
            Triple("BracketLeft", "BracketLeft", 0xDB), Triple("[", "BracketLeft", 0xDB),
            Triple("BracketRight", "BracketRight", 0xDD), Triple("]", "BracketRight", 0xDD),
            Triple("Backquote", "Backquote", 0xC0), Triple("`", "Backquote", 0xC0),
        )
        for ((raw, canonical, vkCode) in cases) {
            assertEquals(raw, HotkeySpec(MOD_ALT, vkCode, "Alt+$canonical"), HotkeyParser.parse("alt+$raw"))
        }
    }

    @Test
    fun `拒绝空串纯修饰键未知键及多个主键`() {
        val invalid = listOf(
            "", "   ", "Ctrl+Alt", "Shift", "Win+Meta", "Unknown", "Ctrl+Unknown",
            "F0", "F25", "Num10", "+", "Ctrl++R", "Ctrl+R+", "+F9", "Ctrl+A+B", "F9+F10",
        )
        invalid.forEach { assertNull("应拒绝：$it", HotkeyParser.parse(it)) }
    }

    @Test
    fun `普通按键没有修饰键时拒绝注册`() {
        val ordinaryKeys = ('A'..'Z').map { it.toString() } +
            (0..9).map { it.toString() } + (0..9).map { "Num$it" } +
            listOf("Insert", "Delete", "Home", "End", "PageUp", "PageDown", "Space", "-", "=", "[", "]", "`")
        ordinaryKeys.forEach { raw ->
            assertNull("不能劫持日常单键：$raw", HotkeyParser.parse(raw))
            assertNotNull("添加修饰键后应合法：$raw", HotkeyParser.parse("Shift+$raw"))
        }
    }

    @Test
    fun `AWT Alt F10 映射正确`() {
        assertEquals(
            HotkeySpec(MOD_ALT, 0x79, "Alt+F10"),
            HotkeyParser.fromAwtKeyEvent(KeyEvent.VK_F10, InputEvent.ALT_DOWN_MASK),
        )
    }

    @Test
    fun `AWT Ctrl Shift R 映射正确`() {
        assertEquals(
            HotkeySpec(MOD_CONTROL or MOD_SHIFT, 0x52, "Ctrl+Shift+R"),
            HotkeyParser.fromAwtKeyEvent(KeyEvent.VK_R, InputEvent.CTRL_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK),
        )
        assertEquals(
            "Ctrl+Alt+Shift+Win+R",
            HotkeyParser.fromAwtKeyEvent(
                KeyEvent.VK_R,
                InputEvent.CTRL_DOWN_MASK or InputEvent.ALT_DOWN_MASK or
                    InputEvent.SHIFT_DOWN_MASK or InputEvent.META_DOWN_MASK,
            )?.displayText,
        )
    }

    @Test
    fun `AWT 纯修饰键不能被当成主键`() {
        listOf(
            KeyEvent.VK_ALT, KeyEvent.VK_CONTROL, KeyEvent.VK_SHIFT,
            KeyEvent.VK_META, KeyEvent.VK_WINDOWS, KeyEvent.VK_ALT_GRAPH,
        ).forEach { keyCode ->
            assertNull(HotkeyParser.fromAwtKeyEvent(keyCode, 0))
            assertNull(HotkeyParser.fromAwtKeyEvent(keyCode, InputEvent.CTRL_DOWN_MASK or InputEvent.ALT_DOWN_MASK))
        }
    }

    @Test
    fun `AWT 高位功能键显式转换为 Win32 连续键码`() {
        for (keyCode in KeyEvent.VK_F1..KeyEvent.VK_F12) {
            val number = keyCode - KeyEvent.VK_F1 + 1
            assertEquals(HotkeySpec(0, 0x70 + number - 1, "F$number"), HotkeyParser.fromAwtKeyEvent(keyCode, 0))
        }
        for (keyCode in KeyEvent.VK_F13..KeyEvent.VK_F24) {
            val number = keyCode - KeyEvent.VK_F13 + 13
            assertEquals(HotkeySpec(0, 0x70 + number - 1, "F$number"), HotkeyParser.fromAwtKeyEvent(keyCode, 0))
        }
    }

    @Test
    fun `AWT 编辑键符号及数字小键盘不直接套用键码`() {
        val cases = listOf(
            KeyEvent.VK_INSERT to "Insert", KeyEvent.VK_DELETE to "Delete",
            KeyEvent.VK_HOME to "Home", KeyEvent.VK_END to "End",
            KeyEvent.VK_PAGE_UP to "PageUp", KeyEvent.VK_PAGE_DOWN to "PageDown",
            KeyEvent.VK_PRINTSCREEN to "PrintScreen", KeyEvent.VK_PAUSE to "Pause",
            KeyEvent.VK_SPACE to "Space", KeyEvent.VK_MINUS to "Minus", KeyEvent.VK_EQUALS to "Equals",
            KeyEvent.VK_OPEN_BRACKET to "BracketLeft", KeyEvent.VK_CLOSE_BRACKET to "BracketRight",
            KeyEvent.VK_BACK_QUOTE to "Backquote",
        )
        for ((keyCode, name) in cases) {
            assertEquals(name, HotkeyParser.parse("Ctrl+$name"), HotkeyParser.fromAwtKeyEvent(keyCode, InputEvent.CTRL_DOWN_MASK))
        }
        for (number in 0..9) {
            assertEquals(
                HotkeyParser.parse("Ctrl+Num$number"),
                HotkeyParser.fromAwtKeyEvent(KeyEvent.VK_NUMPAD0 + number, InputEvent.CTRL_DOWN_MASK),
            )
            assertEquals(
                HotkeyParser.parse("Ctrl+$number"),
                HotkeyParser.fromAwtKeyEvent(KeyEvent.VK_0 + number, InputEvent.CTRL_DOWN_MASK),
            )
        }
    }

    @Test
    fun `AWT 与文本解析执行相同的单键安全限制`() {
        listOf(KeyEvent.VK_A, KeyEvent.VK_0, KeyEvent.VK_NUMPAD1, KeyEvent.VK_SPACE, KeyEvent.VK_INSERT, KeyEvent.VK_MINUS)
            .forEach { assertNull(HotkeyParser.fromAwtKeyEvent(it, 0)) }
        assertEquals(HotkeyParser.parse("Pause"), HotkeyParser.fromAwtKeyEvent(KeyEvent.VK_PAUSE, 0))
        assertEquals(HotkeyParser.parse("PrintScreen"), HotkeyParser.fromAwtKeyEvent(KeyEvent.VK_PRINTSCREEN, 0))
        assertNull(HotkeyParser.fromAwtKeyEvent(KeyEvent.VK_UNDEFINED, InputEvent.CTRL_DOWN_MASK))
        assertNull(HotkeyParser.fromAwtKeyEvent(KeyEvent.VK_ENTER, InputEvent.CTRL_DOWN_MASK))
    }

    @Test
    fun `Compose 便利入口复用 AWT 映射与安全校验`() {
        assertEquals(
            HotkeyParser.parse("Ctrl+Alt+Shift+Win+F24"),
            HotkeyParser.fromComposeKey(KeyEvent.VK_F24, isCtrl = true, isAlt = true, isShift = true, isMeta = true),
        )
        assertNull(HotkeyParser.fromComposeKey(KeyEvent.VK_ALT, isCtrl = true, isAlt = true, isShift = false, isMeta = false))
        assertNull(HotkeyParser.fromComposeKey(KeyEvent.VK_R, isCtrl = false, isAlt = false, isShift = false, isMeta = false))
    }

    @Test
    fun `format 规范修饰键顺序且不展示防连发标志`() {
        assertEquals("F9", HotkeyParser.format(0, 0x78))
        assertEquals(
            "Ctrl+Alt+Shift+Win+Num1",
            HotkeyParser.format(MOD_WIN or MOD_SHIFT or MOD_ALT or MOD_CONTROL or MOD_NOREPEAT, 0x61),
        )
        assertEquals("Ctrl+Minus", HotkeyParser.format(MOD_CONTROL, 0xBD))
        assertEquals("Ctrl+VK_0xFF", HotkeyParser.format(MOD_CONTROL, 0xFF))
    }
}
