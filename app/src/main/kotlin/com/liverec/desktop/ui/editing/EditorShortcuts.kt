package com.liverec.desktop.ui.editing

/** 方向键微调的步长（毫秒）。按 30fps 一帧算，比逐毫秒步进好用得多。 */
const val FRAME_STEP_MILLIS: Long = 33L

/**
 * 剪辑工作台的键盘命令。
 *
 * 抽成枚举而不是直接写在 `onKeyEvent` 里，是因为这里最容易犯的错是**静默错位**：
 * 空格本该播放/暂停，却因为焦点落在一个可点击控件上而被当成「激活」。
 * 见 [EditorShortcut.resolve]。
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
    ;

    companion object {
        /**
         * 把一次按键解析成命令。
         *
         * @param key 按键名，取 `Key` 的 `name`（`Spacebar` / `Delete` / `DirectionLeft` …）。
         * @param ctrl 是否按住 Ctrl。
         * @param shift 是否按住 Shift。
         * @param textEditing 焦点是否在文本输入框里 —— 此时除 Esc 外一律不拦截，
         *   否则用户想在「图片时长」里打个空格都会被吃掉。
         */
        fun resolve(key: String, ctrl: Boolean, shift: Boolean, textEditing: Boolean): EditorShortcut? {
            // 桌面端 `Key` 没有 `name`，`toString()` 给出的就是 `Key.Spacebar` 这种形式，
            // 所以两种写法都得认。
            val normalized = key.removePrefix("Key.")
            if (textEditing) {
                return if (normalized == "Escape") EXIT_TEXT_EDIT else null
            }
            return when {
                ctrl && normalized == "Z" -> if (shift) REDO else UNDO
                ctrl && normalized == "Y" -> REDO
                normalized == "Spacebar" -> TOGGLE_PLAY
                normalized == "S" -> SPLIT
                normalized == "Delete" || normalized == "Backspace" -> DELETE
                normalized == "DirectionLeft" -> NUDGE_LEFT
                normalized == "DirectionRight" -> NUDGE_RIGHT
                normalized == "Escape" -> BACK
                else -> null
            }
        }
    }
}
