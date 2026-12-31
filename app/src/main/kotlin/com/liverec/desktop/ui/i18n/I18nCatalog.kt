package com.liverec.desktop.ui.i18n

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import org.json.JSONObject
import java.util.EnumMap

/**
 * 轻量 JSON 资源包多语言引擎（与既有 `AppStrings` / `MonitorStrings` / `LibraryStrings` / `EditingStrings` 无缝共存）。
 *
 * - 简体中文 (`ZH_CN`) 直接原样返回源文案，对现有中文 UI 与中文单测零影响；
 * - 其余 8 种语言（繁中 / 英 / 日 / 韩 / 西 / 法 / 德 / 俄）从 `resources/i18n/<module>_<lang>.json`
 *   延迟加载并缓存于内存，切换语言时免重启即时热更新；
 * - 占位符采用单遍正则替换 `{0}`、`{1}`…，避免实参中含花括号引发二次误替换。
 */
object I18nCatalog {

    /** 已启用的分模块资源包前缀列表，随各批国际化进度增量注册。 */
    internal val REGISTERED_BUNDLES: List<String> = listOf(
        "core",
        "player",
        "settings",
        "editor",
        "sniffer",
        "guide",
    )

    private val PLACEHOLDER_REGEX = Regex("""\{(\d+)\}""")
    private val cacheLock = Any()
    private val tables = EnumMap<AppLanguage, Map<String, String>>(AppLanguage::class.java)

    /** 查询指定语言的译文；缺失时回退英文再回退中文原文。 */
    fun tr(language: AppLanguage, zh: String): String {
        if (zh.isEmpty() || language == AppLanguage.ZH_CN) return zh
        val localized = tableFor(language)[zh]
        if (!localized.isNullOrEmpty()) return localized
        if (language != AppLanguage.EN) {
            val enFallback = tableFor(AppLanguage.EN)[zh]
            if (!enFallback.isNullOrEmpty()) return enFallback
        }
        return zh
    }

    /** 格式化带 `{0}`、`{1}` 占位符的本地化文案（单遍替换，绝不二次展开参数内容）。 */
    fun format(language: AppLanguage, zhTemplate: String, vararg args: Any?): String {
        val template = tr(language, zhTemplate)
        if (args.isEmpty()) return template
        return PLACEHOLDER_REGEX.replace(template) { match ->
            val idx = match.groupValues[1].toIntOrNull()
            if (idx != null && idx in args.indices) args[idx]?.toString().orEmpty() else match.value
        }
    }

    /** 返回某语言已加载的完整译文映射（供单测核验完整度与占位符一致性）。 */
    internal fun tableFor(language: AppLanguage): Map<String, String> {
        if (language == AppLanguage.ZH_CN) return emptyMap()
        synchronized(cacheLock) {
            tables[language]?.let { return it }
            val merged = LinkedHashMap<String, String>(512)
            for (bundle in REGISTERED_BUNDLES) {
                loadBundleInto(bundle, language, merged)
            }
            val frozen = merged.toMap()
            tables[language] = frozen
            return frozen
        }
    }

    /** 读取指定模块 + 语言的单个 JSON 资源包（缺失返回 null，供单测按包核验）。 */
    internal fun loadSingleBundle(bundle: String, language: AppLanguage): Map<String, String>? {
        val resourcePath = "/i18n/${bundle}_${language.code}.json"
        val stream = I18nCatalog::class.java.getResourceAsStream(resourcePath) ?: return null
        val text = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val json = JSONObject(text)
        val out = LinkedHashMap<String, String>(json.length())
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = json.optString(key, "")
            if (value.isNotEmpty()) out[key] = value
        }
        return out
    }

    private fun loadBundleInto(
        bundle: String,
        language: AppLanguage,
        target: MutableMap<String, String>,
    ) {
        val loaded = runCatching { loadSingleBundle(bundle, language) }.getOrNull() ?: return
        target.putAll(loaded)
    }

    /** 仅测试用：清空内存缓存。 */
    internal fun clearCacheForTest() {
        synchronized(cacheLock) { tables.clear() }
    }
}

/** Compose 内按当前界面语言翻译纯文本。 */
@Composable
@ReadOnlyComposable
fun tr(zh: String): String = I18nCatalog.tr(LocalAppLanguage.current, zh)

/** Compose 内按当前界面语言翻译并格式化 `{0}`、`{1}` 占位符。 */
@Composable
@ReadOnlyComposable
fun tr(zhTemplate: String, vararg args: Any?): String =
    I18nCatalog.format(LocalAppLanguage.current, zhTemplate, *args)
