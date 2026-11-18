package com.liverec.desktop.data

import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.platform.QUALITY_AUTO
import com.liverec.desktop.translate.isSafeSubtitleBaseUrl
import org.json.JSONArray
import org.json.JSONObject

/**
 * 配置的 JSON 编解码。
 */
internal object ConfigCodec {

    // ------------------------------------------------------------------ 配置

    fun encodeConfig(config: MonitorConfig): JSONObject = JSONObject().apply {
        put("aiProfiles", JSONArray().apply { config.aiProfiles.forEach { p -> put(JSONObject().apply {
            put("id", p.id); put("name", p.name); put("protocol", p.protocol.key)
            put("baseUrl", p.baseUrl); put("model", p.model)
            put("customHeaders", p.customHeaders); put("localNoKey", p.localNoKey)
        }) } })
        put("activeAiProfileId", config.activeAiProfileId)
        put("visionAiProfileId", config.visionAiProfileId)
        put("aiFrameCount", config.aiFrameCount)
        put("autoSubtitle", config.autoSubtitle)
        put("subtitleProjectPath", config.subtitleProjectPath)
        put("subtitlePythonPath", config.subtitlePythonPath)
        put("subtitleExecutablePath", config.subtitleExecutablePath)
        put("subtitleLanguage", config.subtitleLanguage)
        put("subtitleTranslate", config.subtitleTranslate)
        put("subtitleAllowNetwork", config.subtitleAllowNetwork)
        put("subtitleModelMode", config.subtitleModelMode)
        put("subtitleAsrModelOverride", config.subtitleAsrModelOverride)
        put("subtitleTranslationBackendOverride", config.subtitleTranslationBackendOverride)
        put("subtitleTranslationModelOverride", config.subtitleTranslationModelOverride)
        put("subtitleTranslationBaseUrlOverride", config.subtitleTranslationBaseUrlOverride.takeIf(::isSafeSubtitleBaseUrl).orEmpty())
        put("subtitleSourceLanguageOverride", config.subtitleSourceLanguageOverride)
        put("subtitleTargetLanguageOverride", config.subtitleTargetLanguageOverride)
        put("subtitleDomainStyleOverride", config.subtitleDomainStyleOverride)
        put("subtitleExportMode", config.subtitleExportMode)
        put("subtitleEnabled", config.subtitleEnabled)
        put("monitoringEnabled", config.monitoringEnabled)
        put("pollIntervalSeconds", config.pollIntervalSeconds)
        put("maxConcurrentRecordings", config.maxConcurrentRecordings)
        put("maxConcurrentConversions", config.maxConcurrentConversions)
        put("autoStartOnBoot", config.autoStartOnBoot)
        put(
            "cleanup",
            JSONObject().apply {
                put("enabled", config.cleanup.enabled)
                put("maxTotalBytes", config.cleanup.maxTotalBytes)
                put("maxAgeDays", config.cleanup.maxAgeDays)
            },
        )
        put("autoConvertToMp4", config.autoConvertToMp4)
        put("deleteSourceAfterConvert", config.deleteSourceAfterConvert)
        put("segmentMinutes", config.segmentMinutes)
        put("recordDanmaku", config.recordDanmaku)

        // 桌面专属字段
        put("recordingRootPath", config.recordingRootPath)
        put("minimizeToTrayOnClose", config.minimizeToTrayOnClose)
        put("desktopNotificationOnLive", config.desktopNotificationOnLive)
        put("ffmpegPath", config.ffmpegPath)
        put("hardwareAcceleration", config.hardwareAcceleration)
        put("customPlayerPath", config.customPlayerPath)
        put("autoLoadDanmaku", config.autoLoadDanmaku)
        put("preventSleepWhileRecording", config.preventSleepWhileRecording)
        put("themeMode", config.themeMode)
        put("recordDanmakuGift", config.recordDanmakuGift)
        put("minGiftPriceRmb", config.minGiftPriceRmb)
        put("recordDanmakuSuperChat", config.recordDanmakuSuperChat)
        put("filterDuplicateDanmaku", config.filterDuplicateDanmaku)
    }

    fun decodeConfig(json: JSONObject) = MonitorConfig(
        aiProfiles = json.optJSONArray("aiProfiles")?.let { array -> (0 until array.length()).mapNotNull { i ->
            array.optJSONObject(i)?.let { p -> AiProfile(
                id = p.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                name = p.optString("name", "模型"), protocol = AiProtocol.fromKey(p.optString("protocol")),
                baseUrl = p.optString("baseUrl"), model = p.optString("model"),
                customHeaders = p.optString("customHeaders"), localNoKey = p.optBoolean("localNoKey", false),
            ).sanitized() }
        } }.orEmpty(),
        activeAiProfileId = json.optString("activeAiProfileId"),
        visionAiProfileId = json.optString("visionAiProfileId"),
        aiFrameCount = json.optInt("aiFrameCount", 12),
        autoSubtitle = json.optBoolean("autoSubtitle", false),
        subtitleProjectPath = json.optString("subtitleProjectPath", ""),
        subtitlePythonPath = json.optString("subtitlePythonPath", ""),
        subtitleExecutablePath = json.optString("subtitleExecutablePath", ""),
        subtitleLanguage = json.optString("subtitleLanguage", "auto"),
        subtitleTranslate = json.optBoolean("subtitleTranslate", false),
        subtitleAllowNetwork = json.optBoolean("subtitleAllowNetwork", false),
        subtitleModelMode = modelMode(json),
        subtitleAsrModelOverride = json.optString("subtitleAsrModelOverride", ""),
        subtitleTranslationBackendOverride = json.optString("subtitleTranslationBackendOverride", ""),
        subtitleTranslationModelOverride = json.optString("subtitleTranslationModelOverride", ""),
        subtitleTranslationBaseUrlOverride = json.optString("subtitleTranslationBaseUrlOverride", "").takeIf(::isSafeSubtitleBaseUrl).orEmpty(),
        subtitleSourceLanguageOverride = json.optString("subtitleSourceLanguageOverride", ""),
        subtitleTargetLanguageOverride = json.optString("subtitleTargetLanguageOverride", ""),
        subtitleDomainStyleOverride = json.optString("subtitleDomainStyleOverride", ""),
        subtitleExportMode = json.optString("subtitleExportMode", "soft"),
        subtitleEnabled = json.optBoolean("subtitleEnabled", true),
        monitoringEnabled = json.optBoolean("monitoringEnabled", true),
        pollIntervalSeconds = json.optInt("pollIntervalSeconds", MonitorConfig.DEFAULT_POLL_SECONDS),
        maxConcurrentRecordings = json.optInt(
            "maxConcurrentRecordings",
            MonitorConfig.DEFAULT_MAX_CONCURRENT_RECORDINGS,
        ),
        maxConcurrentConversions = json.optInt(
            "maxConcurrentConversions",
            MonitorConfig.DEFAULT_MAX_CONCURRENT_CONVERSIONS,
        ),
        autoStartOnBoot = json.optBoolean("autoStartOnBoot", false),
        cleanup = json.optJSONObject("cleanup")?.let { c ->
            CleanupPolicy(
                enabled = c.optBoolean("enabled", false),
                maxTotalBytes = c.optLong("maxTotalBytes", CleanupPolicy.DEFAULT_MAX_TOTAL_BYTES),
                maxAgeDays = c.optInt("maxAgeDays", 0),
            )
        } ?: CleanupPolicy.DEFAULT,
        autoConvertToMp4 = json.optBoolean("autoConvertToMp4", true),
        deleteSourceAfterConvert = json.optBoolean("deleteSourceAfterConvert", false),
        segmentMinutes = json.optInt("segmentMinutes", MonitorConfig.DEFAULT_SEGMENT_MINUTES),
        recordDanmaku = json.optBoolean("recordDanmaku", true),

        // 桌面专属字段
        recordingRootPath = json.optString("recordingRootPath", MonitorConfig.defaultRecordingRoot()),
        minimizeToTrayOnClose = json.optBoolean("minimizeToTrayOnClose", true),
        desktopNotificationOnLive = json.optBoolean("desktopNotificationOnLive", true),
        ffmpegPath = json.optString("ffmpegPath", MonitorConfig.defaultFfmpegPath()),
        hardwareAcceleration = json.optString("hardwareAcceleration", "auto"),
        customPlayerPath = json.optString("customPlayerPath", ""),
        autoLoadDanmaku = json.optBoolean("autoLoadDanmaku", true),
        preventSleepWhileRecording = json.optBoolean("preventSleepWhileRecording", true),
        themeMode = json.optString("themeMode", "dark"),
        recordDanmakuGift = json.optBoolean("recordDanmakuGift", false),
        minGiftPriceRmb = json.optInt("minGiftPriceRmb", 1),
        recordDanmakuSuperChat = json.optBoolean("recordDanmakuSuperChat", true),
        filterDuplicateDanmaku = json.optBoolean("filterDuplicateDanmaku", true),
    ).sanitized()

    private fun modelMode(json: JSONObject): String {
        if(json.has("subtitleModelMode")) return if(json.optString("subtitleModelMode")=="override") "override" else "follow"
        val fields=listOf("subtitleAsrModelOverride","subtitleTranslationBackendOverride","subtitleTranslationModelOverride",
            "subtitleTranslationBaseUrlOverride","subtitleSourceLanguageOverride","subtitleTargetLanguageOverride","subtitleDomainStyleOverride")
        return if(json.optString("subtitleLanguage","auto")!="auto" || fields.any {json.optString(it).isNotBlank()}) "override" else "follow"
    }

    // ------------------------------------------------------------------ 主播

    fun encodeStreamer(streamer: Streamer): JSONObject = JSONObject().apply {
        put("id", streamer.id)
        put("platform", streamer.platform.key)
        put("roomInput", streamer.roomInput)
        put("roomId", streamer.roomId)
        put("displayName", streamer.displayName)
        put("enabled", streamer.enabled)
        put("addedAtMillis", streamer.addedAtMillis)
        put("lastLiveAtMillis", streamer.lastLiveAtMillis)
        put("lastLiveStartAtMillis", streamer.lastLiveStartAtMillis)
        put("lastRecordedAtMillis", streamer.lastRecordedAtMillis)
        put("quality", streamer.quality)
        put("segmentMinutes", streamer.segmentMinutes)
        put("autoRecord", streamer.autoRecord)
        put("recordDanmaku", streamer.recordDanmaku)
        put("autoConvertToMp4", streamer.autoConvertToMp4)
        put("deleteSourceAfterConvert", streamer.deleteSourceAfterConvert)
        put("recordDanmakuGift", streamer.recordDanmakuGift)
        put("recordDanmakuSuperChat", streamer.recordDanmakuSuperChat)
        put("keepForever", streamer.keepForever)
    }

    fun decodeStreamer(json: JSONObject, retired: Set<PlatformId> = Platforms.retired): Streamer? {
        val platform = PlatformId.fromKey(json.optString("platform")) ?: return null
        if (platform in retired) return null

        val roomId = json.optString("roomId").takeIf { it.isNotBlank() } ?: return null
        val id = json.optString("id").takeIf { it.isNotBlank() }
            ?: "${platform.key}:$roomId"
        return Streamer(
            id = id,
            platform = platform,
            roomInput = json.optString("roomInput", roomId),
            roomId = roomId,
            displayName = json.optString("displayName"),
            enabled = json.optBoolean("enabled", true),
            addedAtMillis = json.optLong("addedAtMillis"),
            lastLiveAtMillis = json.optLong("lastLiveAtMillis"),
            lastLiveStartAtMillis = json.optLong("lastLiveStartAtMillis"),
            lastRecordedAtMillis = json.optLong("lastRecordedAtMillis"),
            quality = json.optInt("quality", QUALITY_AUTO),
            segmentMinutes = json.optInt("segmentMinutes", SEGMENT_INHERIT),
            autoRecord = json.optBoolean("autoRecord", true),
            recordDanmaku = json.optInt("recordDanmaku", DANMAKU_INHERIT),
            autoConvertToMp4 = json.optInt("autoConvertToMp4", INHERIT_SWITCH),
            deleteSourceAfterConvert = json.optInt("deleteSourceAfterConvert", INHERIT_SWITCH),
            recordDanmakuGift = json.optInt("recordDanmakuGift", INHERIT_SWITCH),
            recordDanmakuSuperChat = json.optInt("recordDanmakuSuperChat", INHERIT_SWITCH),
            keepForever = json.optBoolean("keepForever", false),
        ).sanitized()
    }

    fun encodeStreamers(streamers: List<Streamer>): JSONArray = JSONArray().apply {
        streamers.forEach { put(encodeStreamer(it)) }
    }

    fun decodeStreamers(array: JSONArray): List<Streamer> =
        (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::decodeStreamer) }
}
