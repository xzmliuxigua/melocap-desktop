package com.liverec.desktop.translate

import com.liverec.desktop.data.AsrEngine
import com.liverec.desktop.data.MonitorConfig

/** 页面统一按执行条件展示，兼容手机端 `subtitleModel.enableTranslation` 与桌面旧版 `subtitleTranslate`。 */
internal fun subtitleTranslationEnabled(config: MonitorConfig): Boolean =
    !config.subtitleRecognizeOnly &&
        (config.subtitleModel.enableTranslation || config.subtitleTranslate) &&
        ModelPresets.canonicalTranslationId(config.subtitleModel.translationProvider) != "NONE"

/** NONE 没有可恢复的服务商，由调用方引导选择，不代用户启用在线服务。 */
internal fun withSubtitleTranslationEnabled(config: MonitorConfig, enabled: Boolean): MonitorConfig {
    if (enabled && ModelPresets.canonicalTranslationId(config.subtitleModel.translationProvider) == "NONE") {
        return config
    }
    return syncLegacySubtitleFields(
        config.copy(
            subtitleRecognizeOnly = !enabled,
            subtitleTranslate = enabled,
            subtitleModel = config.subtitleModel.copy(enableTranslation = enabled),
        ),
    )
}

/** 选模型只修改槽位配置；显式点击启用或处于当前引擎时才切换当前模型。 */
internal fun withPickedSubtitleModel(
    config: MonitorConfig,
    providerId: String,
    model: String,
    baseUrl: String,
): MonitorConfig {
    val canonical = ModelPresets.canonicalTranslationId(providerId)
    val slot = EngineCatalog.resolveTranslationSlot(config.subtitleModel, canonical)
    val current = ModelPresets.canonicalTranslationId(config.subtitleModel.translationProvider) == canonical
    val next = EngineCatalog.applyTranslationSelection(
        cfg = config.subtitleModel,
        providerId = canonical,
        model = model,
        baseUrl = baseUrl.ifBlank { slot.baseUrl },
        thinking = slot.thinking,
        activate = current,
    ).copy(enableTranslation = config.subtitleModel.enableTranslation)
    return syncLegacySubtitleFields(config.copy(subtitleModel = next))
}

/** 供引擎子页面使用的生效服务商标识，翻译未真正开启时返回 NONE。 */
internal fun activeTranslationProviderId(config: MonitorConfig): String =
    if (subtitleTranslationEnabled(config)) {
        ModelPresets.canonicalTranslationId(config.subtitleModel.translationProvider)
    } else {
        "NONE"
    }

/** 保持桌面旧版扁平字段（`subtitleTranslate`、`subtitleEngineMode`、`subtitleTargetLanguage` 等）与 `subtitleModel` 同步。 */
internal fun syncLegacySubtitleFields(config: MonitorConfig): MonitorConfig {
    val m = config.subtitleModel
    val transActive = !config.subtitleRecognizeOnly &&
        m.enableTranslation &&
        ModelPresets.canonicalTranslationId(m.translationProvider) != "NONE"
    val engineMode = if (m.asrEngine == AsrEngine.SENSEVOICE_LOCAL) "local" else "cloud"
    return config.copy(
        subtitleTranslate = transActive,
        subtitleEngineMode = engineMode,
        subtitleTargetLanguage = m.targetLang.ifBlank { config.subtitleTargetLanguage },
        subtitleAsrModel = if (engineMode == "local") m.asrLocalModelId else m.asrModel.ifBlank { config.subtitleAsrModel },
        subtitleAsrApiUrl = if (engineMode == "cloud") m.asrEndpoint else config.subtitleAsrApiUrl,
        subtitleTranslateApiUrl = if (m.translationBaseUrl.isNotBlank()) m.translationBaseUrl else config.subtitleTranslateApiUrl,
        subtitleTranslateModel = if (m.translationModel.isNotBlank()) m.translationModel else config.subtitleTranslateModel,
    )
}
