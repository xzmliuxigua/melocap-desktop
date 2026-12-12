package com.liverec.desktop.ui.i18n

/**
 * 桌面端界面多语言定义（简体中文 + 8 种主流语言 = 共 9 种，支持免重启热切换）。
 *
 * [nativeName] 始终采用该语言自身的原生写法，方便用户在任何语言下都能辨认并切回母语；
 * [shortCode] 用于侧边栏左下角极简语言切换胶囊的紧凑显示。
 */
enum class AppLanguage(
    val code: String,
    val nativeName: String,
    val shortCode: String,
) {
    ZH_CN("zh-CN", "简体中文", "简中"),
    ZH_TW("zh-TW", "繁體中文", "繁中"),
    EN("en", "English", "EN"),
    JA("ja", "日本語", "JP"),
    KO("ko", "한국어", "KR"),
    ES("es", "Español", "ES"),
    FR("fr", "Français", "FR"),
    DE("de", "Deutsch", "DE"),
    RU("ru", "Русский", "RU"),
    ;

    companion object {
        fun fromCode(raw: String?): AppLanguage {
            val normalized = raw?.trim().orEmpty()
            return entries.firstOrNull { it.code.equals(normalized, ignoreCase = true) } ?: ZH_CN
        }
    }
}
