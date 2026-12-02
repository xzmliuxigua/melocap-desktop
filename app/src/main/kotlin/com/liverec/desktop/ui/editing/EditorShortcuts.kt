package com.liverec.desktop.ui.editing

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
            if (alt) return null

            val isZ = normalized.equals("Z", ignoreCase = true)
            val isY = normalized.equals("Y", ignoreCase = true)
            val isS = normalized.equals("S", ignoreCase = true)
            val isSpace = normalized == "Spacebar" || normalized == "Space" || normalized == "空格"
            val isDelete = normalized == "Delete" ||
                normalized == "Backspace" ||
                normalized == "Back Space" ||
                normalized == "退格" ||
                normalized == "删除"
            val isLeft = normalized == "DirectionLeft" || normalized == "Left" || normalized == "向左箭头"
            val isRight = normalized == "DirectionRight" || normalized == "Right" || normalized == "向右箭头"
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
                ctrl && !shift && isS -> SAVE
                ctrl && isZoomReset -> ZOOM_RESET
                ctrl && isZoomIn -> ZOOM_IN
                ctrl && isZoomOut -> ZOOM_OUT
                !ctrl && shift && isLeft -> STEP_BACK_LARGE
                !ctrl && shift && isRight -> STEP_FORWARD_LARGE
                !ctrl && !shift && isSpace -> TOGGLE_PLAY
                !ctrl && !shift && isS -> SPLIT
                !ctrl && isDelete -> DELETE
                !ctrl && isLeft -> NUDGE_LEFT
                !ctrl && isRight -> NUDGE_RIGHT
                !ctrl && isEscape -> BACK
                else -> null
            }
        }
    }
}
