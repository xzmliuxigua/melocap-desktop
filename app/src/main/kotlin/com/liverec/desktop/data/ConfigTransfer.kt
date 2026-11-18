package com.liverec.desktop.data

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 配置的导出与导入。
 */
internal object ConfigTransfer {

    const val KIND = "liverec-config"
    const val FORMAT_VERSION = 1
    const val MIME = "application/json"

    fun suggestedFileName(nowMillis: Long): String =
        "liverec-config-${stamp(nowMillis)}.json"

    fun export(config: MonitorConfig, streamers: List<Streamer>, nowMillis: Long): String =
        JSONObject().apply {
            put("kind", KIND)
            put("version", FORMAT_VERSION)
            put("exportedAtMillis", nowMillis)
            put("config", ConfigCodec.encodeConfig(config).apply { remove("subtitleExecutablePath") })
            put("streamers", ConfigCodec.encodeStreamers(streamers))
        }.toString(2)

    fun parse(text: String): ImportedConfig? {
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val kind = root.optString("kind")
        if (kind.isNotEmpty() && kind != KIND) return null
        val version = root.optInt("version", FORMAT_VERSION)
        if (version !in 1..FORMAT_VERSION) return null
        val array = root.optJSONArray("streamers") ?: return null
        val rawConfig = root.optJSONObject("config")
        return ImportedConfig(
            config = rawConfig?.let(ConfigCodec::decodeConfig),
            streamers = ConfigCodec.decodeStreamers(array),
            rawCount = array.length(),
            exportedAtMillis = root.optLong("exportedAtMillis", 0L),
            rawConfig = rawConfig,
        )
    }

    fun applyImportedConfig(local: MonitorConfig, imported: ImportedConfig): MonitorConfig {
        val raw = imported.rawConfig ?: return local
        val decoded = imported.config ?: return local
        val cRaw = raw.optJSONObject("cleanup")
        return local.copy(
            pollIntervalSeconds = if (raw.has("pollIntervalSeconds")) decoded.pollIntervalSeconds else local.pollIntervalSeconds,
            maxConcurrentRecordings = if (raw.has("maxConcurrentRecordings")) decoded.maxConcurrentRecordings else local.maxConcurrentRecordings,
            maxConcurrentConversions = if (raw.has("maxConcurrentConversions")) decoded.maxConcurrentConversions else local.maxConcurrentConversions,
            segmentMinutes = if (raw.has("segmentMinutes")) decoded.segmentMinutes else local.segmentMinutes,
            recordDanmaku = if (raw.has("recordDanmaku")) decoded.recordDanmaku else local.recordDanmaku,
            autoConvertToMp4 = if (raw.has("autoConvertToMp4")) decoded.autoConvertToMp4 else local.autoConvertToMp4,
            deleteSourceAfterConvert = if (raw.has("deleteSourceAfterConvert")) decoded.deleteSourceAfterConvert else local.deleteSourceAfterConvert,
            recordDanmakuGift = if (raw.has("recordDanmakuGift")) decoded.recordDanmakuGift else local.recordDanmakuGift,
            minGiftPriceRmb = if (raw.has("minGiftPriceRmb")) decoded.minGiftPriceRmb else local.minGiftPriceRmb,
            recordDanmakuSuperChat = if (raw.has("recordDanmakuSuperChat")) decoded.recordDanmakuSuperChat else local.recordDanmakuSuperChat,
            filterDuplicateDanmaku = if (raw.has("filterDuplicateDanmaku")) decoded.filterDuplicateDanmaku else local.filterDuplicateDanmaku,
            autoSubtitle = if (raw.has("autoSubtitle")) decoded.autoSubtitle else local.autoSubtitle,
            subtitleProjectPath = if (raw.has("subtitleProjectPath")) decoded.subtitleProjectPath else local.subtitleProjectPath,
            subtitlePythonPath = if (raw.has("subtitlePythonPath")) decoded.subtitlePythonPath else local.subtitlePythonPath,
            subtitleModelMode = if (raw.has("subtitleModelMode")) decoded.subtitleModelMode else local.subtitleModelMode,
            subtitleAsrModelOverride = if (raw.has("subtitleAsrModelOverride")) decoded.subtitleAsrModelOverride else local.subtitleAsrModelOverride,
            subtitleTranslationBackendOverride = if (raw.has("subtitleTranslationBackendOverride")) decoded.subtitleTranslationBackendOverride else local.subtitleTranslationBackendOverride,
            subtitleTranslationModelOverride = if (raw.has("subtitleTranslationModelOverride")) decoded.subtitleTranslationModelOverride else local.subtitleTranslationModelOverride,
            subtitleTranslationBaseUrlOverride = if (raw.has("subtitleTranslationBaseUrlOverride")) decoded.subtitleTranslationBaseUrlOverride else local.subtitleTranslationBaseUrlOverride,
            subtitleSourceLanguageOverride = if (raw.has("subtitleSourceLanguageOverride")) decoded.subtitleSourceLanguageOverride else local.subtitleSourceLanguageOverride,
            subtitleTargetLanguageOverride = if (raw.has("subtitleTargetLanguageOverride")) decoded.subtitleTargetLanguageOverride else local.subtitleTargetLanguageOverride,
            subtitleDomainStyleOverride = if (raw.has("subtitleDomainStyleOverride")) decoded.subtitleDomainStyleOverride else local.subtitleDomainStyleOverride,
            subtitleLanguage = if (raw.has("subtitleLanguage")) decoded.subtitleLanguage else local.subtitleLanguage,
            subtitleTranslate = if (raw.has("subtitleTranslate")) decoded.subtitleTranslate else local.subtitleTranslate,
            subtitleAllowNetwork = if (raw.has("subtitleAllowNetwork")) decoded.subtitleAllowNetwork else local.subtitleAllowNetwork,
            subtitleExportMode = if (raw.has("subtitleExportMode")) decoded.subtitleExportMode else local.subtitleExportMode,
            subtitleEnabled = if (raw.has("subtitleEnabled")) decoded.subtitleEnabled else local.subtitleEnabled,
            cleanup = if (cRaw != null) {
                local.cleanup.copy(
                    enabled = if (cRaw.has("enabled")) decoded.cleanup.enabled else local.cleanup.enabled,
                    maxTotalBytes = if (cRaw.has("maxTotalBytes")) decoded.cleanup.maxTotalBytes else local.cleanup.maxTotalBytes,
                    maxAgeDays = if (cRaw.has("maxAgeDays")) decoded.cleanup.maxAgeDays else local.cleanup.maxAgeDays,
                )
            } else local.cleanup,
        ).sanitized()
    }

    fun merge(local: List<Streamer>, incoming: List<Streamer>): MergeOutcome {
        val existing = local.mapTo(HashSet()) { it.sessionKey }
        val added = ArrayList<Streamer>()
        incoming.forEach { streamer ->
            if (existing.add(streamer.sessionKey)) added += streamer
        }
        return MergeOutcome(
            streamers = local + added,
            added = added.size,
            duplicates = incoming.size - added.size,
        )
    }

    private fun stamp(millis: Long): String =
        SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(millis))
}

internal data class ImportedConfig(
    val config: MonitorConfig?,
    val streamers: List<Streamer>,
    val rawCount: Int,
    val exportedAtMillis: Long,
    val rawConfig: JSONObject? = null,
) {
    val unreadableCount: Int get() = rawCount - streamers.size
}

internal data class MergeOutcome(
    val streamers: List<Streamer>,
    val added: Int,
    val duplicates: Int,
) {
    val localCount: Int get() = streamers.size - added
}
