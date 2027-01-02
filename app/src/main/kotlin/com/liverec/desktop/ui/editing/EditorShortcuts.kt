package com.liverec.desktop.ui.editing

import androidx.compose.ui.input.key.Key

/** 方向键微调的步长（毫秒）。按 30fps 一帧算，比逐毫秒步进好用得多。 */
const val FRAME_STEP_MILLIS: Long = 33L

/** Shift + 方向键粗调步长（毫秒）。 */
const val LARGE_STEP_MILLIS: Long = 1_000L

/**
 * 剪辑工作台的键盘命令。
 *
 * 抽成枚举而不是直接写在 `onKeyEvent` 里，是因为这里最容易犯的错是**静默错位**：
 * 空格本该播放/暂停，却因为焦点落在一个可点击控件上而被当成「激活」；
 * 单键（S / Space / Delete / 方向键）如果不守卫 `!ctrl && !alt`，按 `Ctrl+S` 保存
 * 反而会把片段一刀切开。见 [EditorShortcut.resolve]。
 */
enum class EditorShortcut {
    /** 播放 / 暂停 */
    TOGGLE_PLAY,

    /** 在播放头处分割 */
    SPLIT,

    /** 删除选中片段 */
    DELETE,

    /** 撤销 */
    UNDO,

    /** 重做 */
    REDO,

    /** 播放头左移一帧 */
    NUDGE_LEFT,

    /** 播放头右移一帧 */
    NUDGE_RIGHT,

    /** 退出当前文本输入 */
    EXIT_TEXT_EDIT,

    /** 返回剪辑列表 */
    BACK,

    /** 立即保存草稿（Ctrl+S） */
    SAVE,

    /** 播放头大幅后退（Shift+Left） */
    STEP_BACK_LARGE,

    /** 播放头大幅前进（Shift+Right） */
    STEP_FORWARD_LARGE,

    /** 时间线放大（Ctrl++ / Ctrl+=） */
    ZOOM_IN,

    /** 时间线缩小（Ctrl+-） */
    ZOOM_OUT,

    /** 时间线重置/适配视口（Ctrl+0） */
    ZOOM_RESET,

    /** 裁剪至播放头左侧并波纹前移（Q） */
    TRIM_LEFT_TO_PLAYHEAD,

    /** 裁剪至播放头右侧（W） */
    TRIM_RIGHT_TO_PLAYHEAD,

    /** 穿梭倒放减速（J：-1x -> -2x -> -4x） */
    SHUTTLE_REVERSE,

    /** 穿梭暂停并复位倍速（K） */
    SHUTTLE_PAUSE,

    /** 穿梭正放倍速（L：1x -> 2x -> 4x） */
    SHUTTLE_FORWARD,

    /** 复制选中片段（Ctrl+D） */
    DUPLICATE,

    /** 复制选中片段到剪贴板（Ctrl+C） */
    COPY,

    /** 在当前位置粘贴剪贴板片段（Ctrl+V） */
    PASTE,

    /** 在播放头处添加时间线标记（Shift+M，避开 M 静音键） */
    ADD_MARKER,

    /** 禁用/隐藏或启用选中片段（V） */
    TOGGLE_DISABLE,

    /** 静音/取消静音选中片段（M） */
    TOGGLE_MUTE,

    /** 跳到时间线开头（Home） */
    JUMP_START,

    /** 跳到时间线末尾（End） */
    JUMP_END,

    /** 跳到上一接缝（[ / Up） */
    PREV_SEAM,

    /** 跳到下一接缝（] / Down） */
    NEXT_SEAM,

    /** 将播放头设为导出入点（I） */
    MARK_IN,

    /** 将播放头设为导出出点（O） */
    MARK_OUT,

    /** 清除入出点标记（Alt+X） */
    CLEAR_MARKS,

    /** 全选时间线片段（Ctrl+A） */
    SELECT_ALL,

    /** 切换时间线磁吸开关（N） */
    TOGGLE_MAGNET,

    /** 切换选择指针工具（A） */
    TOOL_SELECT,

    /** 切换剃刀切割工具（B） */
    TOOL_RAZOR,

    /** 打包选中片段为复合片段（Ctrl+G / Alt+G） */
    COMPOUND_PACK,

    /** 解除复合片段（Ctrl+Shift+G） */
    COMPOUND_UNPACK,

    /** 显示快捷键速查浮层（?） */
    SHOW_HELP,
    ;

    companion object {
        /**
         * 把一次按键解析成命令。
         *
         * @param key 按键名，支持 Compose `Key.Spacebar`、`Spacebar` 以及桌面 AWT `Key: Space` 形式。
         * @param ctrl 是否按住 Ctrl。
         * @param shift 是否按住 Shift。
         * @param textEditing 焦点是否在文本输入框里 —— 此时除 Esc 外一律不拦截，
         *   否则用户想在「图片时长」里打个空格都会被吃掉。
         * @param alt 是否按住 Alt —— 避免与系统/菜单快捷键冲突。
         */
        fun resolve(
            key: String,
            ctrl: Boolean,
            shift: Boolean,
            textEditing: Boolean,
            alt: Boolean = false,
        ): EditorShortcut? {
            // 桌面端 Compose `Key.toString()` 可能是 `Key.Spacebar` 或 `Key: Space`（来自 AWT KeyEvent.getKeyText），
            // 两种写法以及常见本地化/小键盘别名都要认。
            val normalized = key
                .removePrefix("Key.")
                .removePrefix("Key: ")
                .trim()
            val isEscape = normalized == "Escape" || normalized == "Esc"
            if (textEditing) {
                return if (isEscape && !ctrl && !alt) EXIT_TEXT_EDIT else null
            }
            val isX = normalized.equals("X", ignoreCase = true)
            val isG = normalized.equals("G", ignoreCase = true)
            if (alt && !ctrl && !shift && isX) return CLEAR_MARKS
            if (alt && !ctrl && !shift && isG) return COMPOUND_PACK
            if (alt) return null

            val isA = normalized.equals("A", ignoreCase = true)
            val isI = normalized.equals("I", ignoreCase = true)
            val isO = normalized.equals("O", ignoreCase = true)
            val isN = normalized.equals("N", ignoreCase = true)
            val isZ = normalized.equals("Z", ignoreCase = true)
            val isY = normalized.equals("Y", ignoreCase = true)
            val isS = normalized.equals("S", ignoreCase = true)
            val isB = normalized.equals("B", ignoreCase = true)
            val isD = normalized.equals("D", ignoreCase = true)
            val isQ = normalized.equals("Q", ignoreCase = true)
            val isW = normalized.equals("W", ignoreCase = true)
            val isJ = normalized.equals("J", ignoreCase = true)
            val isK = normalized.equals("K", ignoreCase = true)
            val isL = normalized.equals("L", ignoreCase = true)
            val isV = normalized.equals("V", ignoreCase = true)
            val isM = normalized.equals("M", ignoreCase = true)
            val isSpace = normalized == "Spacebar" || normalized == "Space" || normalized == "空格"
            val isDelete = normalized == "Delete" ||
                normalized == "Backspace" ||
                normalized == "Back Space" ||
                normalized == "退格" ||
                normalized == "删除"
            val isLeft = normalized == "DirectionLeft" || normalized == "Left" || normalized == "向左箭头"
            val isRight = normalized == "DirectionRight" || normalized == "Right" || normalized == "向右箭头"
            val isUp = normalized == "DirectionUp" || normalized == "Up" || normalized == "向上箭头"
            val isDown = normalized == "DirectionDown" || normalized == "Down" || normalized == "向下箭头"
            val isHome = normalized == "MoveHome" || normalized == "Home"
            val isEnd = normalized == "MoveEnd" || normalized == "End"
            val isHelp = normalized == "?" ||
                normalized == "Question" ||
                (shift && (normalized == "Slash" || normalized == "/"))
            val isLeftBracket = normalized == "LeftBracket" || normalized == "[" || normalized == "Open Bracket"
            val isRightBracket = normalized == "RightBracket" || normalized == "]" || normalized == "Close Bracket"
            val isZoomIn = normalized == "Plus" ||
                normalized == "Equals" ||
                normalized == "Equal" ||
                normalized == "+" ||
                normalized == "=" ||
                normalized == "NumPadAdd" ||
                normalized == "NumPad +" ||
                normalized == "Add" ||
                normalized == "等号" ||
                normalized == "加号" ||
                normalized == "小键盘 +"
            val isZoomOut = normalized == "Minus" ||
                normalized == "-" ||
                normalized == "NumPadSubtract" ||
                normalized == "NumPad -" ||
                normalized == "Subtract" ||
                normalized == "减号" ||
                normalized == "小键盘 -"
            val isZoomReset = normalized == "Zero" ||
                normalized == "0" ||
                normalized == "NumPad0" ||
                normalized == "NumPad-0" ||
                normalized == "NumPad 0" ||
                normalized == "小键盘-0" ||
                normalized == "小键盘 0"

            return when {
                ctrl && isZ -> if (shift) REDO else UNDO
                ctrl && isY -> REDO
                ctrl && !shift && isA -> SELECT_ALL
                ctrl && !shift && isS -> SAVE
                ctrl && !shift && isB -> SPLIT
                ctrl && !shift && isD -> DUPLICATE
                ctrl && !shift && isG -> COMPOUND_PACK
                ctrl && shift && isG -> COMPOUND_UNPACK
                ctrl && !shift && normalized.equals("c", ignoreCase = true) -> COPY
                ctrl && !shift && normalized.equals("v", ignoreCase = true) -> PASTE
                !ctrl && shift && isM -> ADD_MARKER
                ctrl && isZoomReset -> ZOOM_RESET
                ctrl && isZoomIn -> ZOOM_IN
                ctrl && isZoomOut -> ZOOM_OUT
                !ctrl && shift && isLeft -> STEP_BACK_LARGE
                !ctrl && shift && isRight -> STEP_FORWARD_LARGE
                !ctrl && !shift && isSpace -> TOGGLE_PLAY
                !ctrl && !shift && isS -> SPLIT
                !ctrl && !shift && isQ -> TRIM_LEFT_TO_PLAYHEAD
                !ctrl && !shift && isW -> TRIM_RIGHT_TO_PLAYHEAD
                !ctrl && !shift && isJ -> SHUTTLE_REVERSE
                !ctrl && !shift && isK -> SHUTTLE_PAUSE
                !ctrl && !shift && isL -> SHUTTLE_FORWARD
                !ctrl && !shift && isV -> TOGGLE_DISABLE
                !ctrl && !shift && isM -> TOGGLE_MUTE
                !ctrl && !shift && isI -> MARK_IN
                !ctrl && !shift && isO -> MARK_OUT
                !ctrl && !shift && isN -> TOGGLE_MAGNET
                !ctrl && !shift && isA -> TOOL_SELECT
                !ctrl && !shift && isB -> TOOL_RAZOR
                !ctrl && isHelp -> SHOW_HELP
                !ctrl && isDelete -> DELETE
                !ctrl && isLeft -> NUDGE_LEFT
                !ctrl && isRight -> NUDGE_RIGHT
                !ctrl && !shift && (isUp || isLeftBracket) -> PREV_SEAM
                !ctrl && !shift && (isDown || isRightBracket) -> NEXT_SEAM
                !ctrl && !shift && isHome -> JUMP_START
                !ctrl && !shift && isEnd -> JUMP_END
                !ctrl && isEscape -> BACK
                else -> null
            }
        }

        /**
         * 基于 Compose 原生 [Key] 解析快捷键；若遇未知映射则回退文本解析，
         * 确保无论系统输入法或平台键盘文本如何变化，空格/删除等单键绝不误识别。
         */
        fun resolveKey(
            key: Key,
            ctrl: Boolean,
            shift: Boolean,
            textEditing: Boolean,
            alt: Boolean = false,
        ): EditorShortcut? {
            if (textEditing) {
                return if (key == Key.Escape && !ctrl && !alt) EXIT_TEXT_EDIT else null
            }
            if (alt && !ctrl && !shift && key == Key.X) return CLEAR_MARKS
            if (alt && !ctrl && !shift && key == Key.G) return COMPOUND_PACK
            if (alt) return null
            return when {
                ctrl && key == Key.Z -> if (shift) REDO else UNDO
                ctrl && key == Key.Y -> REDO
                ctrl && !shift && key == Key.A -> SELECT_ALL
                ctrl && !shift && key == Key.S -> SAVE
                ctrl && !shift && key == Key.B -> SPLIT
                ctrl && !shift && key == Key.D -> DUPLICATE
                ctrl && !shift && key == Key.G -> COMPOUND_PACK
                ctrl && shift && key == Key.G -> COMPOUND_UNPACK
                ctrl && !shift && key == Key.C -> COPY
                ctrl && !shift && key == Key.V -> PASTE
                !ctrl && shift && key == Key.M -> ADD_MARKER
                ctrl && (key == Key.Zero || key == Key.NumPad0) -> ZOOM_RESET
                ctrl && (key == Key.Plus || key == Key.Equals || key == Key.NumPadAdd) -> ZOOM_IN
                ctrl && (key == Key.Minus || key == Key.NumPadSubtract) -> ZOOM_OUT
                !ctrl && shift && key == Key.DirectionLeft -> STEP_BACK_LARGE
                !ctrl && shift && key == Key.DirectionRight -> STEP_FORWARD_LARGE
                !ctrl && !shift && key == Key.Spacebar -> TOGGLE_PLAY
                !ctrl && !shift && key == Key.S -> SPLIT
                !ctrl && !shift && key == Key.Q -> TRIM_LEFT_TO_PLAYHEAD
                !ctrl && !shift && key == Key.W -> TRIM_RIGHT_TO_PLAYHEAD
                !ctrl && !shift && key == Key.J -> SHUTTLE_REVERSE
                !ctrl && !shift && key == Key.K -> SHUTTLE_PAUSE
                !ctrl && !shift && key == Key.L -> SHUTTLE_FORWARD
                !ctrl && !shift && key == Key.V -> TOGGLE_DISABLE
                !ctrl && !shift && key == Key.M -> TOGGLE_MUTE
                !ctrl && !shift && key == Key.I -> MARK_IN
                !ctrl && !shift && key == Key.O -> MARK_OUT
                !ctrl && !shift && key == Key.N -> TOGGLE_MAGNET
                !ctrl && !shift && key == Key.A -> TOOL_SELECT
                !ctrl && !shift && key == Key.B -> TOOL_RAZOR
                !ctrl && shift && key == Key.Slash -> SHOW_HELP
                !ctrl && (key == Key.Delete || key == Key.Backspace) -> DELETE
                !ctrl && key == Key.DirectionLeft -> NUDGE_LEFT
                !ctrl && key == Key.DirectionRight -> NUDGE_RIGHT
                !ctrl && !shift && (key == Key.DirectionUp || key == Key.LeftBracket) -> PREV_SEAM
                !ctrl && !shift && (key == Key.DirectionDown || key == Key.RightBracket) -> NEXT_SEAM
                !ctrl && !shift && (key == Key.MoveHome || key == Key.Home) -> JUMP_START
                !ctrl && !shift && key == Key.MoveEnd -> JUMP_END
                !ctrl && key == Key.Escape -> BACK
                else -> resolve(
                    key = key.toString(),
                    ctrl = ctrl,
                    shift = shift,
                    textEditing = false,
                    alt = false,
                )
            }
        }
    }
}
