package com.liverec.desktop.translate

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

private val subtitleSourceLanguages = setOf("auto", "ja", "en", "ko", "zh", "yue", "ru", "de", "fr", "es", "pt", "it", "th", "vi", "id", "ar", "hi", "tr", "pl", "nl", "uk")
private val subtitleTargetLanguages = (subtitleSourceLanguages - setOf("auto", "yue", "zh")) + setOf("zh-Hans", "zh-Hant")
private val subtitleBackends = setOf("none", "local_nmt", "cloud", "custom", "free")
private val subtitleDomains = setOf("general", "game_anime", "business", "academic", "entertainment")
private val catalogId = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,99}")

data class SubtitleModelOption(
    val id: String,
    val name: String,
    val backend: String = "",
    val available: Boolean,
    val selected: Boolean = false,
    val sourceLanguages: List<String> = emptyList(),
    val targetLanguages: List<String> = emptyList(),
)

data class SubtitleTranslatorSettings(
    val sourceLanguage: String = "ja",
    val targetLanguage: String = "zh-Hans",
    val asrEngine: String = "local_sensevoice",
    val localAsrModel: String = "sensevoice-small",
    val translationBackend: String = "cloud",
    val recognizeOnly: Boolean = false,
    val translationModel: String = "",
    val translationBaseUrl: String = "",
    val translationBaseUrlRedacted: Boolean = false,
    val domainStyle: String = "general",
    val hasTranslationKey: Boolean = false,
)

data class TranslatorSettingsSnapshot(
    val settings: SubtitleTranslatorSettings,
    val asrModels: List<SubtitleModelOption>,
    val translationModels: List<SubtitleModelOption>,
    val jobOverridesVersion: Int = 0,
)

data class EffectiveSubtitleSettings(
    val localAsrModel: String,
    val translationBackend: String,
    val recognizeOnly: Boolean,
    val translationModel: String,
    val translationBaseUrl: String,
    val sourceLanguage: String,
    val targetLanguage: String,
    val domainStyle: String,
    val translationBaseUrlRedacted: Boolean = false,
) {
    fun toJobJson(): String = JSONObject()
        .put("schema_version", 1)
        .put("asr_engine", "local_sensevoice")
        .put("local_asr_model", localAsrModel)
        .put("translation_backend", translationBackend)
        .put("recognize_only", recognizeOnly)
        .put("translation_model", translationModel)
        .apply {
            require(isSafeSubtitleBaseUrl(translationBaseUrl)) { "仅支持标准 API 路径；特殊地址请留空沿用西瓜翻译" }
            if (!translationBaseUrlRedacted) put("translation_base_url", translationBaseUrl)
        }
        .put("source_language", sourceLanguage)
        .put("target_language", targetLanguage)
        .put("domain_style", domainStyle)
        .toString()
}

fun com.liverec.desktop.data.MonitorConfig.effectiveSubtitleSettings(snapshot: TranslatorSettingsSnapshot?): EffectiveSubtitleSettings? {
    val current = snapshot?.settings ?: return null
    val override = subtitleModelMode == "override"
    val backend = subtitleTranslationBackendOverride.takeIf { override && it.isNotBlank() } ?: current.translationBackend
    require(!override || isSafeSubtitleBaseUrl(subtitleTranslationBaseUrlOverride)) { "仅支持标准 API 路径；特殊地址请留空沿用西瓜翻译" }
    val model = subtitleTranslationModelOverride.takeIf { override && it.isNotBlank() }
        ?: if (backend == current.translationBackend) current.translationModel
        else snapshot.translationModels.firstOrNull { it.backend == backend && it.selected }?.id
            ?: snapshot.translationModels.firstOrNull { it.backend == backend }?.id.orEmpty()
    val baseUrl = subtitleTranslationBaseUrlOverride.takeIf { override && it.isNotBlank() } ?: current.translationBaseUrl
    return EffectiveSubtitleSettings(
        localAsrModel = subtitleAsrModelOverride.takeIf { override && it.isNotBlank() } ?: current.localAsrModel,
        translationBackend = backend,
        recognizeOnly = !subtitleTranslate || backend == "none",
        translationModel = if (backend == "none" || backend == "free") "" else model,
        translationBaseUrl = if (backend == "custom") baseUrl else "",
        translationBaseUrlRedacted = backend == "custom" && current.translationBaseUrlRedacted &&
            !(override && subtitleTranslationBaseUrlOverride.isNotBlank()),
        sourceLanguage = subtitleSourceLanguageOverride.takeIf { override && it.isNotBlank() } ?: current.sourceLanguage,
        targetLanguage = subtitleTargetLanguageOverride.takeIf { override && it.isNotBlank() } ?: current.targetLanguage,
        domainStyle = subtitleDomainStyleOverride.takeIf { override && it.isNotBlank() } ?: current.domainStyle,
    )
}

fun com.liverec.desktop.data.MonitorConfig.hasSubtitleModelOverrides(): Boolean = subtitleModelMode == "override" && listOf(
    subtitleAsrModelOverride, subtitleTranslationBackendOverride, subtitleTranslationModelOverride,
    subtitleTranslationBaseUrlOverride, subtitleSourceLanguageOverride, subtitleTargetLanguageOverride,
    subtitleDomainStyleOverride,
).any(String::isNotBlank)

internal fun parseTranslatorSettingsSnapshot(event: JSONObject): TranslatorSettingsSnapshot? {
    if (!event.has("job_overrides_version")) return null
    val version = event.get("job_overrides_version")
    require(version is Int && version == 1) { "字幕模型覆盖协议版本无效" }
    val encoded = event.get("model_settings_json")
    require(encoded is String && encoded.length <= 65536) { "字幕模型能力数据无效" }
    val root = StrictEventJson(encoded, allowNested = true).parse()
    require(root.keys().asSequence().toSet() == setOf("schema_version", "settings", "asr_models", "translation_models") && root.get("schema_version") is Int && root.getInt("schema_version") == 1) { "字幕模型能力数据版本无效" }
    val settingsJson = root.getJSONObject("settings")
    require(settingsJson.keys().asSequence().toSet() == setOf(
        "source_language", "target_language", "asr_engine", "local_asr_model", "translation_backend",
        "recognize_only", "translation_model", "translation_base_url", "translation_base_url_redacted",
        "domain_style", "has_translation_key",
    )) { "字幕模型设置字段不匹配" }
    val source = settingsJson.getString("source_language")
    val target = settingsJson.getString("target_language")
    val backend = settingsJson.getString("translation_backend")
    val model = settingsJson.getString("local_asr_model")
    val translationModel = settingsJson.getString("translation_model")
    val baseUrl = settingsJson.getString("translation_base_url")
    val domain = settingsJson.getString("domain_style")
    val asrEngine = settingsJson.getString("asr_engine")
    require(source in subtitleSourceLanguages && target in subtitleTargetLanguages && backend in subtitleBackends)
    require(asrEngine in setOf("local_sensevoice", "aliyun_fun_asr", "generic_openai"))
    require(catalogId.matches(model) && (translationModel.isEmpty() || translationModel.length <= 200))
    require(domain in subtitleDomains)
    val redacted = settingsJson.get("translation_base_url_redacted")
    val keyPresent = settingsJson.get("has_translation_key")
    val recognizeOnly = settingsJson.get("recognize_only")
    require(redacted is Boolean && keyPresent is Boolean && recognizeOnly is Boolean)
    require(baseUrl.length <= 2048 && isSafeSubtitleBaseUrl(baseUrl))
    val asrModels = parseModelCatalog(root.getJSONArray("asr_models"), translation = false)
    val translationModels = parseModelCatalog(root.getJSONArray("translation_models"), translation = true)
    require(asrModels.any { it.id == model }) { "当前本地识别模型不在目录中" }
    if (backend == "local_nmt") require(translationModels.any { it.id == translationModel }) { "当前本地翻译模型不在目录中" }
    return TranslatorSettingsSnapshot(
        settings = SubtitleTranslatorSettings(source, target, asrEngine, model, backend,
            recognizeOnly, translationModel, baseUrl, redacted, domain, keyPresent),
        asrModels = asrModels,
        translationModels = translationModels,
        jobOverridesVersion = version,
    )
}

private fun parseModelCatalog(array: JSONArray, translation: Boolean): List<SubtitleModelOption> {
    require(array.length() <= 100) { "字幕模型目录过大" }
    val result = (0 until array.length()).map { index ->
        val item = array.getJSONObject(index)
        val required = if (translation) setOf("id", "name", "backend", "available") else setOf("id", "name", "available")
        val keys=item.keys().asSequence().toSet()
        val optional=if(translation) setOf("selected", "source_languages", "target_languages") else emptySet()
        require(keys.containsAll(required) && (keys-required-optional).isEmpty()) { "字幕模型目录字段不匹配" }
        val id = item.getString("id")
        val name = item.getString("name")
        val available = item.get("available")
        require(id.isNotBlank() && id.length <= 200 && id.none { it < ' ' } && (translation || catalogId.matches(id)) && name.isNotBlank() && name.length <= 240 && available is Boolean)
        val itemBackend = if (translation) item.getString("backend") else ""
        if (translation) require(itemBackend in setOf("local_nmt", "cloud", "custom"))
        val selected=if(item.has("selected")) item.get("selected").also {require(it is Boolean)} as Boolean else false
        fun languageList(field: String): List<String> {
            if(!item.has(field)) return emptyList()
            val a=item.getJSONArray(field)
            require(a.length()<=64)
            return (0 until a.length()).map {i -> a.getString(i).also {require(it in subtitleSourceLanguages || it in subtitleTargetLanguages)} }
        }
        SubtitleModelOption(id, name, itemBackend, available, selected, languageList("source_languages"), languageList("target_languages"))
    }
    require(result.map { it.backend to it.id }.distinct().size == result.size) { "字幕模型目录含重复项" }
    return result
}

internal fun isSafeSubtitleBaseUrl(value: String): Boolean {
    if (value.isEmpty()) return true
    if (value.length > 2048 || value.any { it <= ' ' }) return false
    return runCatching {
        val uri = URI(value)
        (uri.scheme == "http" || uri.scheme == "https") && !uri.host.isNullOrBlank() &&
            uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
            uri.rawPath.orEmpty().trimEnd('/') in setOf("", "/v1", "/v2", "/v3", "/api", "/api/v1", "/api/v2", "/openai/v1", "/compatible-mode/v1")
    }.getOrDefault(false)
}

fun com.liverec.desktop.data.MonitorConfig.followTranslatorModels() = copy(
    subtitleModelMode="follow", subtitleAsrModelOverride="", subtitleTranslationBackendOverride="",
    subtitleTranslationModelOverride="", subtitleTranslationBaseUrlOverride="", subtitleSourceLanguageOverride="",
    subtitleTargetLanguageOverride="", subtitleDomainStyleOverride="",
)

fun com.liverec.desktop.data.MonitorConfig.copyTranslatorModels(snapshot: TranslatorSettingsSnapshot) = copy(
    subtitleModelMode="override", subtitleAsrModelOverride=snapshot.settings.localAsrModel,
    subtitleTranslationBackendOverride=snapshot.settings.translationBackend,
    subtitleTranslationModelOverride=snapshot.settings.translationModel,
    subtitleTranslationBaseUrlOverride=snapshot.settings.translationBaseUrl,
    subtitleSourceLanguageOverride=snapshot.settings.sourceLanguage,
    subtitleTargetLanguageOverride=snapshot.settings.targetLanguage,
    subtitleDomainStyleOverride=snapshot.settings.domainStyle,
)
