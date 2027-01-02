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
object ConfigCodec {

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
        put("subtitleModuleEnabled", config.subtitleModuleEnabled)
        put("subtitleEngineMode", config.subtitleEngineMode)
        put("subtitleAsrApiUrl", config.subtitleAsrApiUrl)
        put("subtitleAsrApiKey", config.subtitleAsrApiKey)
        put("subtitleAsrModel", config.subtitleAsrModel)
        put("subtitleTranslateApiUrl", config.subtitleTranslateApiUrl)
        put("subtitleTranslateApiKey", config.subtitleTranslateApiKey)
        put("subtitleTranslateModel", config.subtitleTranslateModel)
        put("subtitleTargetLanguage", config.subtitleTargetLanguage)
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
        put("subtitleRecognizeOnly", config.subtitleRecognizeOnly)
        encodeSubtitleModel(this, config.subtitleModel)
        encodeSubtitleStyle(this, config.subtitleStyle)
        put("monitoringEnabled", config.monitoringEnabled)
        put("pollIntervalSeconds", config.pollIntervalSeconds)
        put("maxConcurrentRecordings", config.maxConcurrentRecordings)
        put("maxConcurrentConversions", config.maxConcurrentConversions)
        put("autoStartOnBoot", config.autoStartOnBoot)
        val cleanCleanup = config.cleanup.sanitized()
        put(
            "cleanup",
            JSONObject().apply {
                put("enabled", cleanCleanup.enabled)
                put("maxTotalBytes", cleanCleanup.maxTotalBytes)
                put("maxAgeDays", cleanCleanup.maxAgeDays)
            },
        )
        put("autoConvertToMp4", config.autoConvertToMp4)
        put("deleteSourceAfterConvert", config.deleteSourceAfterConvert)
        put("segmentMinutes", config.segmentMinutes)
        put("recordDanmaku", config.recordDanmaku)
        put("replayDurationSeconds", config.replayDurationSeconds)
        put("replayMaxBufferBytes", config.replayMaxBufferBytes)
        put("replayBufferStorageMode", config.replayBufferStorageMode.id)
        put("replayAutoSaveOnDanmakuSurge", config.replayAutoSaveOnDanmakuSurge)
        put("replaySurgeSensitivity", config.replaySurgeSensitivity.id)
        put("replaySurgeCooldownSeconds", config.replaySurgeCooldownSeconds)
        put("replaySurgeCustomEnabled", true)
        put("replaySurgeWindowSeconds", config.replaySurgeWindowSeconds)
        put("replaySurgeMinBurstCount", config.replaySurgeMinBurstCount)
        put("replaySurgeMinMultiplier", sanitizeReplaySurgeMinMultiplier(config.replaySurgeMinMultiplier))
        put("replaySurgePreSeconds", config.replaySurgePreSeconds)
        put("replaySurgePostSeconds", config.replaySurgePostSeconds)
        put("replaySurgeSmartExtend", config.replaySurgeSmartExtend)
        put("replaySurgeMaxPostSeconds", config.replaySurgeMaxPostSeconds)
        put("replaySurgeSmartScoring", config.replaySurgeSmartScoring)
        put("replaySurgeBitrateLagCompensation", config.replaySurgeBitrateLagCompensation)
        put("replaySurgeQuietTailSeconds", sanitizeReplaySurgeQuietTailSeconds(config.replaySurgeQuietTailSeconds))
        put("replaySurgeAutoBookmarks", config.replaySurgeAutoBookmarks)
        put("replayManualIncrementalSave", config.replayManualIncrementalSave)
        put("replayHotkeyAction", config.replayHotkeyAction.id)
        put(
            "replayManualForwardPreSeconds",
            sanitizeReplayManualForwardPreSeconds(config.replayManualForwardPreSeconds),
        )
        put(
            "replayManualForwardPostSeconds",
            sanitizeReplayManualForwardPostSeconds(config.replayManualForwardPostSeconds),
        )
        put(
            "replayManualIncrementalOverlapSeconds",
            sanitizeReplayManualIncrementalOverlapSeconds(config.replayManualIncrementalOverlapSeconds),
        )
        put(
            "replaySurgeBitrateLagMaxSeconds",
            sanitizeReplaySurgeBitrateLagMaxSeconds(config.replaySurgeBitrateLagMaxSeconds),
        )
        val cleanReplayCleanup = config.replayCleanup.sanitized()
        put(
            "replayCleanup",
            JSONObject().apply {
                put("enabled", cleanReplayCleanup.enabled)
                put("maxTotalBytes", cleanReplayCleanup.maxTotalBytes)
                put("maxAgeDays", cleanReplayCleanup.maxAgeDays)
                put("preferKeepHighValue", cleanReplayCleanup.preferKeepHighValue)
            },
        )

        // 桌面专属字段
        put("replayHotkeyEnabled", config.replayHotkeyEnabled)
        put("replayHotkey", config.replayHotkey)
        put("recordingRootPath", config.recordingRootPath)
        put("sessionDirNameTemplate", config.sessionDirNameTemplate)
        put("exportFileNameTemplate", config.exportFileNameTemplate)
        put("minimizeToTrayOnClose", config.minimizeToTrayOnClose)
        put("desktopNotificationOnLive", config.desktopNotificationOnLive)
        put("ffmpegPath", config.ffmpegPath)
        put("hardwareAcceleration", config.hardwareAcceleration)
        put("customPlayerPath", config.customPlayerPath)
        put("autoLoadDanmaku", config.autoLoadDanmaku)
        put("preventSleepWhileRecording", config.preventSleepWhileRecording)
        put("themeMode", config.themeMode)
        put("card3dEffectsEnabled", config.card3dEffectsEnabled)
        put("uiRenderApi", MonitorConfig.sanitizeUiRenderApi(config.uiRenderApi))
        put("recordingBackendMode", MonitorConfig.sanitizeRecordingBackendMode(config.recordingBackendMode))
        put("appLanguage", MonitorConfig.sanitizeAppLanguage(config.appLanguage))
        put("recordDanmakuGift", config.recordDanmakuGift)
        put("minGiftPriceRmb", config.minGiftPriceRmb)
        put("recordDanmakuSuperChat", config.recordDanmakuSuperChat)
        put("filterDuplicateDanmaku", config.danmakuFilter.collapseDuplicates)
        encodeDanmakuStyle(this, config.danmakuStyle)
        encodeDanmakuFilter(this, config.danmakuFilter)
        if (config.libraryRoomOrder.isNotEmpty()) {
            put("libraryRoomOrder", JSONArray(config.libraryRoomOrder))
        }
        encodeClipEditorLayout(this, config.clipEditorLayout)
        encodeBilibiliUpload(this, config.bilibiliUpload)
        encodeMultiViewPrefs(this, config.multiViewPrefs)
    }

    fun decodeConfig(json: JSONObject): MonitorConfig {
        val filterJson = json.optJSONObject("danmakuFilter")
        val decodedFilterDuplicate = when {
            filterJson?.has("collapseDuplicates") == true ->
                filterJson.optBoolean("collapseDuplicates", DanmakuFilterConfig().collapseDuplicates)
            json.has("filterDuplicateDanmaku") ->
                json.optBoolean("filterDuplicateDanmaku", DanmakuFilterConfig().collapseDuplicates)
            json.has("collapseSimilarDanmaku") ->
                json.optBoolean("collapseSimilarDanmaku", DanmakuFilterConfig().collapseDuplicates)
            else -> DanmakuFilterConfig().collapseDuplicates
        }
        val rawSurgePreSeconds = json.optInt(
            "replaySurgePreSeconds",
            MonitorConfig.DEFAULT_REPLAY_SURGE_PRE_SECONDS,
        )
        val rawSurgePostSeconds = json.optInt(
            "replaySurgePostSeconds",
            MonitorConfig.DEFAULT_REPLAY_SURGE_POST_SECONDS,
        )
        val decodedManualForwardPreSeconds = if (
            json.has("replayManualForwardPreSeconds") && !json.isNull("replayManualForwardPreSeconds")
        ) {
            json.optInt(
                "replayManualForwardPreSeconds",
                MonitorConfig.DEFAULT_REPLAY_MANUAL_FORWARD_PRE_SECONDS,
            )
        } else {
            MonitorConfig.REPLAY_SURGE_PRE_FOLLOW_WINDOW
        }
        val legacySensitivity = ReplaySurgeSensitivity.fromId(json.optString("replaySurgeSensitivity"))
        val hasAnyNumericSurgeField = json.has("replaySurgeWindowSeconds") ||
            json.has("replaySurgeMinBurstCount") ||
            json.has("replaySurgeMinMultiplier")
        val legacyCustomFlagPresent = json.has("replaySurgeCustomEnabled")
        val migrateLegacyPreset = json.has("replaySurgeSensitivity") &&
            ((legacyCustomFlagPresent && !json.optBoolean("replaySurgeCustomEnabled", false)) ||
                (!legacyCustomFlagPresent && !hasAnyNumericSurgeField))
        val migratedSurgeDefaults = if (migrateLegacyPreset) {
            legacySensitivity.defaultParams
        } else {
            ReplaySurgeParams()
        }
        val decodedManualForwardPostSeconds = if (
            json.has("replayManualForwardPostSeconds") && !json.isNull("replayManualForwardPostSeconds")
        ) {
            json.optInt(
                "replayManualForwardPostSeconds",
                MonitorConfig.DEFAULT_REPLAY_MANUAL_FORWARD_POST_SECONDS,
            )
        } else {
            val cleanLegacyPost = sanitizeReplaySurgePostSeconds(rawSurgePostSeconds)
            if (cleanLegacyPost == 0) {
                MonitorConfig.DEFAULT_REPLAY_SURGE_POST_SECONDS
            } else {
                maxOf(10, cleanLegacyPost)
            }
        }
        return MonitorConfig(
        aiProfiles = json.optJSONArray("aiProfiles")?.let { array -> (0 until array.length()).mapNotNull { i ->
            array.optJSONObject(i)?.let { p -> AiProfile(
                id = p.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                name = p.optString("name", "模型"), protocol = AiProtocol.fromKey(p.optString("protocol")),
                baseUrl = p.optString("baseUrl"), model = p.optString("model"),
                customHeaders = p.optString("customHeaders"), localNoKey = p.optBoolean("localNoKey", false),
            ).sanitized() }
        } }.orEmpty(),
        activeAiProfileId = json.optString("activeAiProfileId").ifBlank { json.optString("aiActiveProfileId") },
        visionAiProfileId = json.optString("visionAiProfileId").ifBlank { json.optString("aiVisionProfileId") },
        aiFrameCount = json.optInt("aiFrameCount", 12),
        autoSubtitle = json.optBoolean("autoSubtitle", false),
        subtitleModuleEnabled = json.optBoolean("subtitleModuleEnabled", true),
        subtitleEngineMode = json.optString("subtitleEngineMode", "local"),
        subtitleAsrApiUrl = json.optString("subtitleAsrApiUrl", ""),
        subtitleAsrApiKey = json.optString("subtitleAsrApiKey", ""),
        subtitleAsrModel = json.optString("subtitleAsrModel", ""),
        subtitleTranslateApiUrl = json.optString("subtitleTranslateApiUrl", ""),
        subtitleTranslateApiKey = json.optString("subtitleTranslateApiKey", ""),
        subtitleTranslateModel = json.optString("subtitleTranslateModel", ""),
        subtitleTargetLanguage = json.optString("subtitleTargetLanguage", "zh-Hans"),
        subtitleProjectPath = json.optString("subtitleProjectPath", ""),
        subtitlePythonPath = json.optString("subtitlePythonPath", ""),
        subtitleExecutablePath = json.optString("subtitleExecutablePath", ""),
        subtitleLanguage = sanitizeSubtitleLanguage(json.optString("subtitleLanguage", "auto")),
        subtitleTranslate = when {
            json.has("subtitleTranslate") -> json.optBoolean("subtitleTranslate", false)
            json.has("subtitleModel") -> {
                val m = decodeSubtitleModel(json.optJSONObject("subtitleModel"))
                m.enableTranslation && !json.optBoolean("subtitleRecognizeOnly", false)
            }
            else -> false
        },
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
        subtitleRecognizeOnly = json.optBoolean("subtitleRecognizeOnly", false),
        subtitleModel = decodeSubtitleModel(json.optJSONObject("subtitleModel")),
        subtitleStyle = decodeSubtitleStyle(json.optJSONObject("subtitleStyle")),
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
        replayDurationSeconds = json.optInt("replayDurationSeconds", MonitorConfig.DEFAULT_REPLAY_DURATION_SECONDS),
        replayMaxBufferBytes = json.optLong("replayMaxBufferBytes", MonitorConfig.DEFAULT_REPLAY_MAX_BUFFER_BYTES),
        replayBufferStorageMode = ReplayBufferStorageMode.fromId(json.optString("replayBufferStorageMode")),
        replayAutoSaveOnDanmakuSurge = json.optBoolean("replayAutoSaveOnDanmakuSurge", true),
        replaySurgeSensitivity = legacySensitivity,
        replaySurgeCooldownSeconds = json.optInt(
            "replaySurgeCooldownSeconds",
            MonitorConfig.DEFAULT_REPLAY_SURGE_COOLDOWN_SECONDS,
        ),
        replaySurgeCustomEnabled = true,
        replaySurgeWindowSeconds = if (migrateLegacyPreset) {
            migratedSurgeDefaults.windowSeconds
        } else {
            json.optInt("replaySurgeWindowSeconds", migratedSurgeDefaults.windowSeconds)
        },
        replaySurgeMinBurstCount = if (migrateLegacyPreset) {
            migratedSurgeDefaults.minBurstCount
        } else {
            json.optInt("replaySurgeMinBurstCount", migratedSurgeDefaults.minBurstCount)
        },
        replaySurgeMinMultiplier = if (migrateLegacyPreset) {
            migratedSurgeDefaults.minMultiplier
        } else {
            json.optDouble("replaySurgeMinMultiplier", migratedSurgeDefaults.minMultiplier)
        },
        replaySurgePreSeconds = rawSurgePreSeconds,
        replaySurgePostSeconds = rawSurgePostSeconds,
        replaySurgeSmartExtend = json.optBoolean("replaySurgeSmartExtend", true),
        replaySurgeMaxPostSeconds = json.optInt(
            "replaySurgeMaxPostSeconds",
            MonitorConfig.DEFAULT_REPLAY_SURGE_MAX_POST_SECONDS,
        ),
        replaySurgeSmartScoring = json.optBoolean("replaySurgeSmartScoring", true),
        replaySurgeBitrateLagCompensation = json.optBoolean("replaySurgeBitrateLagCompensation", true),
        replaySurgeQuietTailSeconds = json.optInt(
            "replaySurgeQuietTailSeconds",
            MonitorConfig.DEFAULT_REPLAY_SURGE_QUIET_TAIL_SECONDS,
        ),
        replaySurgeAutoBookmarks = json.optBoolean("replaySurgeAutoBookmarks", true),
        replayManualIncrementalSave = json.optBoolean("replayManualIncrementalSave", true),
        replayHotkeyAction = ReplayHotkeyAction.fromId(json.optString("replayHotkeyAction")),
        replayManualForwardPreSeconds = decodedManualForwardPreSeconds,
        replayManualForwardPostSeconds = decodedManualForwardPostSeconds,
        replayManualIncrementalOverlapSeconds = json.optInt(
            "replayManualIncrementalOverlapSeconds",
            MonitorConfig.DEFAULT_REPLAY_MANUAL_INCREMENTAL_OVERLAP_SECONDS,
        ),
        replaySurgeBitrateLagMaxSeconds = json.optInt(
            "replaySurgeBitrateLagMaxSeconds",
            MonitorConfig.DEFAULT_REPLAY_SURGE_BITRATE_LAG_MAX_SECONDS,
        ),
        replayCleanup = json.optJSONObject("replayCleanup")?.let { rc ->
            ReplayCleanupPolicy(
                enabled = rc.optBoolean("enabled", false),
                maxTotalBytes = rc.optLong("maxTotalBytes", ReplayCleanupPolicy.DEFAULT_MAX_TOTAL_BYTES),
                maxAgeDays = rc.optInt("maxAgeDays", ReplayCleanupPolicy.DEFAULT_MAX_AGE_DAYS),
                preferKeepHighValue = rc.optBoolean("preferKeepHighValue", true),
            )
        } ?: ReplayCleanupPolicy.DEFAULT,

        // 桌面专属字段
        replayHotkeyEnabled = json.optBoolean("replayHotkeyEnabled", true),
        replayHotkey = json.optString("replayHotkey", MonitorConfig.DEFAULT_REPLAY_HOTKEY),
        recordingRootPath = json.optString("recordingRootPath", MonitorConfig.defaultRecordingRoot()),
        sessionDirNameTemplate = if (json.has("sessionDirNameTemplate") && !json.isNull("sessionDirNameTemplate")) {
            json.optString(
                "sessionDirNameTemplate",
                com.liverec.desktop.core.FileNamingTemplate.DEFAULT_SESSION_DIR_TEMPLATE,
            )
        } else {
            com.liverec.desktop.core.FileNamingTemplate.DEFAULT_SESSION_DIR_TEMPLATE
        },
        exportFileNameTemplate = if (json.has("exportFileNameTemplate") && !json.isNull("exportFileNameTemplate")) {
            json.optString(
                "exportFileNameTemplate",
                com.liverec.desktop.core.FileNamingTemplate.DEFAULT_EXPORT_FILE_TEMPLATE,
            )
        } else {
            com.liverec.desktop.core.FileNamingTemplate.DEFAULT_EXPORT_FILE_TEMPLATE
        },
        minimizeToTrayOnClose = json.optBoolean("minimizeToTrayOnClose", true),
        desktopNotificationOnLive = json.optBoolean("desktopNotificationOnLive", true),
        ffmpegPath = json.optString("ffmpegPath", MonitorConfig.defaultFfmpegPath()),
        hardwareAcceleration = json.optString("hardwareAcceleration", "auto"),
        customPlayerPath = json.optString("customPlayerPath", ""),
        autoLoadDanmaku = json.optBoolean("autoLoadDanmaku", true),
        preventSleepWhileRecording = json.optBoolean("preventSleepWhileRecording", true),
        themeMode = json.optString("themeMode", "dark"),
        card3dEffectsEnabled = json.optBoolean("card3dEffectsEnabled", true),
        uiRenderApi = MonitorConfig.sanitizeUiRenderApi(
            json.optString("uiRenderApi", MonitorConfig.UI_RENDER_API_AUTO),
        ),
        recordingBackendMode = MonitorConfig.sanitizeRecordingBackendMode(
            json.optString("recordingBackendMode", MonitorConfig.RECORDING_BACKEND_AUTO),
        ),
        appLanguage = MonitorConfig.sanitizeAppLanguage(
            json.optString("appLanguage", MonitorConfig.DEFAULT_APP_LANGUAGE),
        ),
        recordDanmakuGift = json.optBoolean("recordDanmakuGift", false),
        minGiftPriceRmb = json.optInt("minGiftPriceRmb", MonitorConfig.DEFAULT_MIN_GIFT_PRICE_RMB),
        recordDanmakuSuperChat = when {
            json.has("recordDanmakuSuperChat") -> json.optBoolean("recordDanmakuSuperChat", true)
            json.has("recordSuperChat") -> json.optBoolean("recordSuperChat", true)
            else -> json.optBoolean("recordSc", true)
        },
        filterDuplicateDanmaku = decodedFilterDuplicate,
        danmakuStyle = decodeDanmakuStyle(json.optJSONObject("danmakuStyle")),
        danmakuFilter = decodeDanmakuFilter(
            json = filterJson,
            legacyCollapseDuplicates = decodedFilterDuplicate,
        ),
        libraryRoomOrder = decodeStringList(json.optJSONArray("libraryRoomOrder")),
        clipEditorLayout = decodeClipEditorLayout(json.optJSONObject("clipEditorLayout")),
        bilibiliUpload = decodeBilibiliUpload(json.optJSONObject("bilibiliUpload")),
        multiViewPrefs = decodeMultiViewPrefs(json.optJSONObject("multiViewPrefs")),
    ).sanitized()
    }

    private fun modelMode(json: JSONObject): String {
        if (json.has("subtitleModelMode")) return if (json.optString("subtitleModelMode") == "override") "override" else "follow"
        val fields = listOf(
            "subtitleAsrModelOverride", "subtitleTranslationBackendOverride", "subtitleTranslationModelOverride",
            "subtitleTranslationBaseUrlOverride", "subtitleSourceLanguageOverride", "subtitleTargetLanguageOverride",
            "subtitleDomainStyleOverride",
        )
        val normalizedLang = json.optString("subtitleLanguage", "auto").ifBlank { "auto" }
        return if (normalizedLang != "auto" || fields.any { json.optString(it).isNotBlank() }) "override" else "follow"
    }

    private fun encodeSubtitleModel(root: JSONObject, model: SubtitleModelConfig) {
        val clean = model.sanitized()
        root.put(
            "subtitleModel",
            JSONObject().apply {
                put("asrEngine", clean.asrEngine.id)
                put("asrEndpoint", clean.asrEndpoint)
                put("asrModel", clean.asrModel)
                put("enableVad", clean.enableVad)
                put("enableTranslation", clean.enableTranslation)
                put("translationProvider", clean.translationProvider)
                put("translationBaseUrl", clean.translationBaseUrl)
                put("translationModel", clean.translationModel)
                put("targetLang", clean.targetLang)
                put("glossaryPrompt", clean.glossaryPrompt)
                put("asrLocalModelId", clean.asrLocalModelId)
                put("vadMinSilenceSec", kotlin.math.round(clean.vadMinSilenceSec * 100.0) / 100.0)
                put("vadMaxSpeechSec", clean.vadMaxSpeechSec)
                put("aiDeepThinking", clean.aiDeepThinking)
                put("asrWorkspaceId", clean.asrWorkspaceId)
                put("asrAppId", clean.asrAppId)
                if (clean.engineConfigs.isNotEmpty()) {
                    put(
                        "engineConfigs",
                        JSONObject().apply {
                            clean.engineConfigs.forEach { (id, slot) ->
                                put(
                                    id,
                                    JSONObject().apply {
                                        put("model", slot.model)
                                        put("baseUrl", slot.baseUrl)
                                        put("thinking", slot.thinking)
                                    },
                                )
                            }
                        },
                    )
                }
                if (clean.asrConfigs.isNotEmpty()) {
                    put(
                        "asrConfigs",
                        JSONObject().apply {
                            clean.asrConfigs.forEach { (id, slot) ->
                                put(
                                    id,
                                    JSONObject().apply {
                                        put("model", slot.model)
                                        put("endpoint", slot.endpoint)
                                        put("workspaceId", slot.workspaceId)
                                        put("appId", slot.appId)
                                    },
                                )
                            }
                        },
                    )
                }
            },
        )
    }

    private fun decodeSubtitleModel(json: JSONObject?): SubtitleModelConfig {
        if (json == null) return SubtitleModelConfig()
        val engineSlots = mutableMapOf<String, EngineSlotConfig>()
        json.optJSONObject("engineConfigs")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val item = obj.optJSONObject(id) ?: continue
                engineSlots[id] = EngineSlotConfig(
                    model = item.optString("model", ""),
                    baseUrl = item.optString("baseUrl", ""),
                    thinking = item.optBoolean("thinking", false),
                )
            }
        }
        val asrSlots = mutableMapOf<String, AsrSlotConfig>()
        json.optJSONObject("asrConfigs")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val item = obj.optJSONObject(id) ?: continue
                asrSlots[id] = AsrSlotConfig(
                    model = item.optString("model", ""),
                    endpoint = item.optString("endpoint", ""),
                    workspaceId = item.optString("workspaceId", ""),
                    appId = item.optString("appId", ""),
                )
            }
        }
        return SubtitleModelConfig(
            asrEngine = AsrEngine.fromId(json.optString("asrEngine", AsrEngine.SENSEVOICE_LOCAL.id)),
            asrEndpoint = json.optString("asrEndpoint", ""),
            asrModel = json.optString("asrModel", "SenseVoiceSmall"),
            enableVad = json.optBoolean("enableVad", true),
            enableTranslation = json.optBoolean("enableTranslation", false),
            translationProvider = json.optString("translationProvider", "ZHIPU"),
            translationBaseUrl = json.optString("translationBaseUrl", ""),
            translationModel = json.optString("translationModel", "glm-4-flash"),
            targetLang = json.optString("targetLang", "zh-Hans"),
            glossaryPrompt = json.optString("glossaryPrompt", ""),
            asrLocalModelId = json.optString("asrLocalModelId", "sensevoice-small")
                .ifBlank { "sensevoice-small" },
            vadMinSilenceSec = json.optDouble("vadMinSilenceSec", 0.35).toFloat(),
            vadMaxSpeechSec = json.optInt("vadMaxSpeechSec", 5),
            aiDeepThinking = json.optBoolean("aiDeepThinking", false),
            asrWorkspaceId = json.optString("asrWorkspaceId", ""),
            asrAppId = json.optString("asrAppId", ""),
            engineConfigs = engineSlots,
            asrConfigs = asrSlots,
        ).sanitized()
    }

    fun encodeSubtitleStyle(root: JSONObject, style: SubtitleStyleConfig) {
        val clean = style.sanitized()
        root.put(
            "subtitleStyle",
            JSONObject().apply {
                put("posYPercent", clean.posYPercent)
                clean.posXPercent?.let { put("posXPercent", it.toDouble()) }
                put("alignMode", clean.alignMode.id)
                put("fontSizeSp", clean.fontSizeSp)
                put("textColorArgb", clean.textColorArgb)
                put("bgOpacityPercent", clean.bgOpacityPercent)
                put("hasShadow", clean.hasShadow)
                if (clean.fancyPresetId != "classic") put("fancyPresetId", clean.fancyPresetId)
                if (clean.karaokeMode != "off") put("karaokeMode", clean.karaokeMode)
                if (clean.highlightColorArgb != 0xFFFFD600L) put("highlightColorArgb", clean.highlightColorArgb)
            },
        )
    }

    fun decodeSubtitleStyle(json: JSONObject?): SubtitleStyleConfig {
        if (json == null) return SubtitleStyleConfig()
        return SubtitleStyleConfig(
            posYPercent = json.optInt("posYPercent", 80),
            posXPercent = if (json.has("posXPercent") && !json.isNull("posXPercent")) {
                json.optDouble("posXPercent", Double.NaN).toFloat()
            } else null,
            alignMode = SubtitleAlign.fromId(json.optString("alignMode", SubtitleAlign.CENTER.id)),
            fontSizeSp = json.optInt("fontSizeSp", 16),
            textColorArgb = json.optLong("textColorArgb", 0xFFFFFFFFL),
            bgOpacityPercent = json.optInt("bgOpacityPercent", 65),
            hasShadow = json.optBoolean("hasShadow", true),
            fancyPresetId = json.optString("fancyPresetId", "classic"),
            karaokeMode = json.optString("karaokeMode", "off"),
            highlightColorArgb = json.optLong("highlightColorArgb", 0xFFFFD600L),
        ).sanitized()
    }

    fun encodeDanmakuStyle(root: JSONObject, style: DanmakuStyleConfig) {
        val clean = style.sanitized()
        root.put(
            "danmakuStyle",
            JSONObject().apply {
                put("fontScale", kotlin.math.round(clean.fontScale * 1000.0) / 1000.0)
                put("opacity", kotlin.math.round(clean.opacity * 1000.0) / 1000.0)
                put("areaRatio", kotlin.math.round(clean.areaRatio * 1000.0) / 1000.0)
                put("speedFactor", kotlin.math.round(clean.speedFactor * 1000.0) / 1000.0)
                put("showNormal", clean.showNormal)
                put("showSuperChat", clean.showSuperChat)
                put("superChatPosX", clean.superChatPosX?.let { kotlin.math.round(it * 10_000.0) / 10_000.0 } ?: JSONObject.NULL)
                put("superChatPosY", clean.superChatPosY?.let { kotlin.math.round(it * 10_000.0) / 10_000.0 } ?: JSONObject.NULL)
                put("superChatScale", clean.superChatScale?.let { kotlin.math.round(it * 1_000.0) / 1_000.0 } ?: JSONObject.NULL)
                put("offsetMillis", clean.offsetMillis)
                put("displayMode", clean.displayMode.id)
                put("chatWidthRatio", kotlin.math.round(clean.chatWidthRatio * 1000.0) / 1000.0)
                put("chatShowUser", clean.chatShowUser)
                put("chatFadeTop", clean.chatFadeTop)
                put("chatPosX", clean.chatPosX?.let { kotlin.math.round(it * 10_000.0) / 10_000.0 } ?: JSONObject.NULL)
                put("chatPosY", clean.chatPosY?.let { kotlin.math.round(it * 10_000.0) / 10_000.0 } ?: JSONObject.NULL)
                put("chatStyle", clean.chatStyle.id)
                put("chatLayout", clean.chatLayout.id)
                put("chatBgOpacity", kotlin.math.round(clean.chatBgOpacity * 1000.0) / 1000.0)
                put("chatCornerRadius", kotlin.math.round(clean.chatCornerRadius * 100.0) / 100.0)
                put("chatShowAvatar", clean.chatShowAvatar)
                put("chatShowMedal", clean.chatShowMedal)
                put("chatShowGifts", clean.chatShowGifts)
                put("chatLineSpacing", kotlin.math.round(clean.chatLineSpacing * 1000.0) / 1000.0)
                put("chatMaxLines", clean.chatMaxLines)
                put("chatMaxItems", clean.chatMaxItems)
                put("chatEnterAnim", clean.chatEnterAnim)
                put("chatEnterAnimStyle", clean.effectiveChatEnterAnim.id)
            },
        )
    }

    fun decodeDanmakuStyle(json: JSONObject?): DanmakuStyleConfig {
        if (json == null) return DanmakuStyleConfig()
        val posX = if (json.has("chatPosX") && !json.isNull("chatPosX")) {
            json.optDouble("chatPosX", Double.NaN).toFloat().takeIf { it.isFinite() }
        } else {
            null
        }
        val posY = if (json.has("chatPosY") && !json.isNull("chatPosY")) {
            json.optDouble("chatPosY", Double.NaN).toFloat().takeIf { it.isFinite() }
        } else {
            null
        }
        val scPosX = if (json.has("superChatPosX") && !json.isNull("superChatPosX")) {
            json.optDouble("superChatPosX", Double.NaN).toFloat().takeIf { it.isFinite() }
        } else {
            null
        }
        val scPosY = if (json.has("superChatPosY") && !json.isNull("superChatPosY")) {
            json.optDouble("superChatPosY", Double.NaN).toFloat().takeIf { it.isFinite() }
        } else {
            null
        }
        val scScale = if (json.has("superChatScale") && !json.isNull("superChatScale")) {
            json.optDouble("superChatScale", Double.NaN).toFloat().takeIf { it.isFinite() }
        } else {
            null
        }
        val rawEnterEnabled = json.optBoolean("chatEnterAnim", true)
        val parsedAnimStyle = if (json.has("chatEnterAnimStyle")) {
            DanmakuChatEnterAnim.fromId(json.optString("chatEnterAnimStyle", ""))
                ?: DanmakuStyleConfig.DEFAULT_CHAT_ENTER_ANIM_STYLE
        } else {
            if (rawEnterEnabled) DanmakuStyleConfig.DEFAULT_CHAT_ENTER_ANIM_STYLE else DanmakuChatEnterAnim.NONE
        }
        val resolvedAnimStyle = if (json.has("chatEnterAnim") && !rawEnterEnabled) {
            DanmakuChatEnterAnim.NONE
        } else {
            parsedAnimStyle
        }
        return DanmakuStyleConfig(
            fontScale = json.optDouble("fontScale", DanmakuStyleConfig.DEFAULT_FONT_SCALE.toDouble()).toFloat(),
            opacity = json.optDouble("opacity", DanmakuStyleConfig.DEFAULT_OPACITY.toDouble()).toFloat(),
            areaRatio = json.optDouble("areaRatio", DanmakuStyleConfig.DEFAULT_AREA_RATIO.toDouble()).toFloat(),
            speedFactor = json.optDouble("speedFactor", DanmakuStyleConfig.DEFAULT_SPEED_FACTOR.toDouble()).toFloat(),
            showNormal = json.optBoolean("showNormal", true),
            showSuperChat = json.optBoolean("showSuperChat", true),
            superChatPosX = scPosX,
            superChatPosY = scPosY,
            offsetMillis = json.optLong("offsetMillis", DanmakuStyleConfig.DEFAULT_OFFSET_MILLIS),
            displayMode = DanmakuDisplayMode.fromId(json.optString("displayMode", "")),
            chatWidthRatio = json.optDouble("chatWidthRatio", DanmakuStyleConfig.DEFAULT_CHAT_WIDTH_RATIO.toDouble()).toFloat(),
            chatShowUser = json.optBoolean("chatShowUser", true),
            chatFadeTop = json.optBoolean("chatFadeTop", true),
            chatPosX = posX,
            chatPosY = posY,
            chatStyle = DanmakuChatStyle.fromId(json.optString("chatStyle", "")),
            chatLayout = DanmakuChatLayoutMode.fromId(json.optString("chatLayout", "")),
            chatBgOpacity = json.optDouble("chatBgOpacity", DanmakuStyleConfig.DEFAULT_CHAT_BG_OPACITY.toDouble()).toFloat(),
            chatCornerRadius = json.optDouble("chatCornerRadius", DanmakuStyleConfig.DEFAULT_CHAT_CORNER_RADIUS.toDouble()).toFloat(),
            chatShowAvatar = json.optBoolean("chatShowAvatar", true),
            chatShowMedal = json.optBoolean("chatShowMedal", true),
            chatShowGifts = json.optBoolean("chatShowGifts", true),
            chatLineSpacing = json.optDouble("chatLineSpacing", DanmakuStyleConfig.DEFAULT_CHAT_LINE_SPACING.toDouble()).toFloat(),
            chatMaxLines = json.optInt("chatMaxLines", DanmakuStyleConfig.DEFAULT_CHAT_MAX_LINES),
            chatMaxItems = json.optInt("chatMaxItems", DanmakuStyleConfig.DEFAULT_CHAT_MAX_ITEMS),
            chatEnterAnim = resolvedAnimStyle != DanmakuChatEnterAnim.NONE,
            chatEnterAnimStyle = resolvedAnimStyle,
            superChatScale = scScale,
        ).sanitized()
    }

    fun encodeDanmakuFilter(root: JSONObject, filter: DanmakuFilterConfig) {
        val clean = filter.sanitized()
        root.put(
            "danmakuFilter",
            JSONObject().apply {
                put("blockedKeywords", JSONArray(clean.blockedKeywords))
                put("blockedRegexes", JSONArray(clean.blockedRegexes))
                put("blockedUsers", JSONArray(clean.blockedUsers))
                put("collapseDuplicates", clean.collapseDuplicates)
                put("duplicateWindowMillis", clean.duplicateWindowMillis)
                put("allowChat", clean.allowChat)
                put("allowGift", clean.allowGift)
                put("allowSuperChat", clean.allowSuperChat)
                put("allowMember", clean.allowMember)
                put("allowOther", clean.allowOther)
                put("filterEmoteOnly", clean.filterEmoteOnly)
                put("filterSymbolOnly", clean.filterSymbolOnly)
                put("minTextLength", clean.minTextLength)
                put("maxTextLength", clean.maxTextLength)
                put("maxPerSecond", clean.maxPerSecond)
            },
        )
    }

    fun decodeDanmakuFilter(
        json: JSONObject?,
        legacyCollapseDuplicates: Boolean = true,
    ): DanmakuFilterConfig {
        if (json == null) {
            return DanmakuFilterConfig(collapseDuplicates = legacyCollapseDuplicates).sanitized()
        }
        return DanmakuFilterConfig(
            blockedKeywords = decodeStringList(json.optJSONArray("blockedKeywords")),
            blockedRegexes = decodeStringList(json.optJSONArray("blockedRegexes")),
            blockedUsers = decodeStringList(json.optJSONArray("blockedUsers")),
            collapseDuplicates = json.optBoolean("collapseDuplicates", legacyCollapseDuplicates),
            duplicateWindowMillis = json.optLong(
                "duplicateWindowMillis",
                DanmakuFilterConfig.DEFAULT_DUPLICATE_WINDOW_MILLIS,
            ),
            allowChat = json.optBoolean("allowChat", true),
            allowGift = json.optBoolean("allowGift", true),
            allowSuperChat = json.optBoolean("allowSuperChat", true),
            allowMember = json.optBoolean("allowMember", true),
            allowOther = json.optBoolean("allowOther", true),
            filterEmoteOnly = json.optBoolean("filterEmoteOnly", false),
            filterSymbolOnly = json.optBoolean("filterSymbolOnly", false),
            minTextLength = json.optInt("minTextLength", 0),
            maxTextLength = json.optInt("maxTextLength", 0),
            maxPerSecond = json.optInt("maxPerSecond", 0),
        ).sanitized()
    }

    private fun encodeClipEditorLayout(root: JSONObject, layout: ClipEditorLayoutPrefs) {
        val clean = layout.sanitized()
        if (clean == ClipEditorLayoutPrefs()) return
        root.put(
            "clipEditorLayout",
            JSONObject().apply {
                put("leftCollapsed", clean.leftCollapsed)
                put("inspectorCollapsed", clean.inspectorCollapsed)
                put("stageFraction", clean.stageFraction.toDouble())
                put("materialWeight", clean.materialWeight.toDouble())
                put("previewWeight", clean.previewWeight.toDouble())
                put("inspectorWeight", clean.inspectorWeight.toDouble())
                if (clean.popoutAlwaysOnTop) put("popoutAlwaysOnTop", true)
                if (clean.popoutWidthDp != ClipEditorLayoutPrefs.DEFAULT_POPOUT_WIDTH_DP) {
                    put("popoutWidthDp", clean.popoutWidthDp)
                }
                if (clean.popoutHeightDp != ClipEditorLayoutPrefs.DEFAULT_POPOUT_HEIGHT_DP) {
                    put("popoutHeightDp", clean.popoutHeightDp)
                }
                clean.popoutX?.let { put("popoutX", it) }
                clean.popoutY?.let { put("popoutY", it) }
            },
        )
    }

    private fun decodeClipEditorLayout(json: JSONObject?): ClipEditorLayoutPrefs {
        if (json == null) return ClipEditorLayoutPrefs()
        val popoutX = if (json.has("popoutX") && !json.isNull("popoutX")) json.optInt("popoutX") else null
        val popoutY = if (json.has("popoutY") && !json.isNull("popoutY")) json.optInt("popoutY") else null
        return ClipEditorLayoutPrefs(
            leftCollapsed = json.optBoolean("leftCollapsed", false),
            inspectorCollapsed = json.optBoolean("inspectorCollapsed", false),
            stageFraction = json.optDouble(
                "stageFraction",
                ClipEditorLayoutPrefs.DEFAULT_STAGE_FRACTION.toDouble(),
            ).toFloat(),
            materialWeight = json.optDouble(
                "materialWeight",
                ClipEditorLayoutPrefs.DEFAULT_MATERIAL_WEIGHT.toDouble(),
            ).toFloat(),
            previewWeight = json.optDouble(
                "previewWeight",
                ClipEditorLayoutPrefs.DEFAULT_PREVIEW_WEIGHT.toDouble(),
            ).toFloat(),
            inspectorWeight = json.optDouble(
                "inspectorWeight",
                ClipEditorLayoutPrefs.DEFAULT_INSPECTOR_WEIGHT.toDouble(),
            ).toFloat(),
            popoutAlwaysOnTop = json.optBoolean("popoutAlwaysOnTop", false),
            popoutWidthDp = json.optInt("popoutWidthDp", ClipEditorLayoutPrefs.DEFAULT_POPOUT_WIDTH_DP),
            popoutHeightDp = json.optInt("popoutHeightDp", ClipEditorLayoutPrefs.DEFAULT_POPOUT_HEIGHT_DP),
            popoutX = popoutX,
            popoutY = popoutY,
        ).sanitized()
    }

    private fun decodeStringList(array: JSONArray?): List<String> {
        if (array == null || array.length() == 0) return emptyList()
        val out = ArrayList<String>(array.length())
        for (i in 0 until array.length()) {
            val value = array.optString(i, "").trim()
            if (value.isNotEmpty()) out += value
        }
        return out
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
        // 旧端只识别 autoRecord，回放模式必须安全降级为仅检测。
        put("autoRecord", streamer.liveMode == LiveTriggerMode.FULL_RECORD)
        put("liveMode", streamer.liveMode.id)
        put("replayDurationSeconds", streamer.replayDurationSeconds)
        put("replayAutoSaveOnSurge", streamer.replayAutoSaveOnSurge)
        put("replaySurgeCustomEnabled", streamer.replaySurgeCustomEnabled)
        put("replaySurgeWindowSeconds", sanitizeReplaySurgeWindowSeconds(streamer.replaySurgeWindowSeconds))
        put("replaySurgeMinBurstCount", sanitizeReplaySurgeMinBurstCount(streamer.replaySurgeMinBurstCount))
        put("replaySurgeMinMultiplier", sanitizeReplaySurgeMinMultiplier(streamer.replaySurgeMinMultiplier))
        put("recordDanmaku", streamer.recordDanmaku)
        put("autoConvertToMp4", streamer.autoConvertToMp4)
        put("deleteSourceAfterConvert", streamer.deleteSourceAfterConvert)
        put("autoUploadBilibili", streamer.autoUploadBilibili)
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
        val liveMode = LiveTriggerMode.fromId(json.optString("liveMode"))
            ?: if (json.optBoolean("autoRecord", true)) LiveTriggerMode.FULL_RECORD else LiveTriggerMode.WATCH_ONLY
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
            autoRecord = liveMode == LiveTriggerMode.FULL_RECORD,
            recordDanmaku = json.optInt("recordDanmaku", DANMAKU_INHERIT),
            autoConvertToMp4 = if (json.has("autoConvertToMp4")) {
                json.optInt("autoConvertToMp4", INHERIT_SWITCH)
            } else {
                json.optInt("autoConvert", INHERIT_SWITCH)
            },
            deleteSourceAfterConvert = json.optInt("deleteSourceAfterConvert", INHERIT_SWITCH),
            autoUploadBilibili = json.optInt("autoUploadBilibili", INHERIT_SWITCH),
            recordDanmakuGift = json.optInt("recordDanmakuGift", INHERIT_SWITCH),
            recordDanmakuSuperChat = when {
                json.has("recordDanmakuSuperChat") -> json.optInt("recordDanmakuSuperChat", INHERIT_SWITCH)
                json.has("recordSuperChat") -> json.optInt("recordSuperChat", INHERIT_SWITCH)
                else -> json.optInt("recordSc", INHERIT_SWITCH)
            },
            keepForever = json.optBoolean("keepForever", false),
            liveMode = liveMode,
            replayDurationSeconds = json.optInt("replayDurationSeconds", REPLAY_DURATION_INHERIT),
            replayAutoSaveOnSurge = json.optInt("replayAutoSaveOnSurge", INHERIT_SWITCH),
            replaySurgeCustomEnabled = json.optBoolean("replaySurgeCustomEnabled", false),
            replaySurgeWindowSeconds = json.optInt(
                "replaySurgeWindowSeconds",
                ReplaySurgeParams.DEFAULT_WINDOW_SECONDS,
            ),
            replaySurgeMinBurstCount = json.optInt(
                "replaySurgeMinBurstCount",
                ReplaySurgeParams.DEFAULT_MIN_BURST_COUNT,
            ),
            replaySurgeMinMultiplier = json.optDouble(
                "replaySurgeMinMultiplier",
                ReplaySurgeParams.DEFAULT_MIN_MULTIPLIER,
            ),
        ).sanitized()
    }

    fun encodeStreamers(streamers: List<Streamer>): JSONArray = JSONArray().apply {
        streamers.forEach { put(encodeStreamer(it)) }
    }

    fun decodeStreamers(array: JSONArray): List<Streamer> =
        (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::decodeStreamer) }

    private fun encodeBilibiliUpload(root: JSONObject, cfg: BilibiliUploadConfig) {
        val clean = cfg.sanitized()
        root.put(
            "bilibiliUpload",
            JSONObject().apply {
                put("autoUploadEnabled", clean.autoUploadEnabled)
                put("copyright", clean.copyright)
                put("sourceTemplate", clean.sourceTemplate)
                put("tid", clean.tid)
                put("titleTemplate", clean.titleTemplate)
                put("tags", clean.tags)
                put("descTemplate", clean.descTemplate)
                put("line", clean.line)
                put("minDurationSeconds", clean.minDurationSeconds)
                put("uploadCover", clean.uploadCover)
                put("versionMode", clean.versionMode.id)
                put("dualPublishMode", clean.dualPublishMode.id)
                put("fallbackToCleanOnBurnFailure", clean.fallbackToCleanOnBurnFailure)
            },
        )
    }

    private fun decodeBilibiliUpload(json: JSONObject?): BilibiliUploadConfig {
        if (json == null) return BilibiliUploadConfig()
        fun strOrDefault(key: String, default: String): String =
            if (json.has(key) && !json.isNull(key)) json.optString(key, default) else default
        return BilibiliUploadConfig(
            autoUploadEnabled = json.optBoolean("autoUploadEnabled", false),
            copyright = json.optInt("copyright", 2),
            sourceTemplate = strOrDefault("sourceTemplate", BilibiliUploadConfig.DEFAULT_SOURCE_TEMPLATE),
            tid = json.optInt("tid", 171),
            titleTemplate = strOrDefault("titleTemplate", BilibiliUploadConfig.DEFAULT_TITLE_TEMPLATE),
            tags = strOrDefault("tags", BilibiliUploadConfig.DEFAULT_TAGS),
            descTemplate = strOrDefault("descTemplate", BilibiliUploadConfig.DEFAULT_DESC_TEMPLATE),
            line = strOrDefault("line", "auto"),
            minDurationSeconds = json.optInt("minDurationSeconds", 60),
            uploadCover = json.optBoolean("uploadCover", true),
            versionMode = BilibiliUploadVersionMode.fromId(strOrDefault("versionMode", BilibiliUploadVersionMode.CLEAN_ONLY.id)),
            dualPublishMode = BilibiliDualPublishMode.fromId(strOrDefault("dualPublishMode", BilibiliDualPublishMode.MULTI_PART.id)),
            fallbackToCleanOnBurnFailure = json.optBoolean("fallbackToCleanOnBurnFailure", true),
        ).sanitized()
    }

    private fun encodeMultiViewPrefs(root: JSONObject, prefs: MultiViewPrefs) {
        val clean = prefs.sanitized()
        root.put(
            "multiViewPrefs",
            JSONObject().apply {
                put("prefsVersion", clean.prefsVersion)
                put("layout", clean.layout.id)
                put("slotStreamerIds", JSONArray(clean.slotStreamerIds))
                put("qualityPreset", clean.qualityPreset.id)
                put("scaleMode", clean.scaleMode.id)
                put("autoFillLive", clean.autoFillLive)
                put("autoReplaceOffline", clean.autoReplaceOffline)
                put("directorCutMode", clean.directorCutMode)
                put("autoFocusOnSurge", clean.autoFocusOnSurge)
                put("autoPeakMarkOnSurge", clean.autoPeakMarkOnSurge)
                put("autoCatchUpLatency", clean.autoCatchUpLatency)
                put("showStreamHealthHud", clean.showStreamHealthHud)
                put("audioNormalizeEnabled", clean.audioNormalizeEnabled)
                put("multiListenDuckingEnabled", clean.multiListenDuckingEnabled)
                put("multiListenDuckRatio", kotlin.math.round(clean.multiListenDuckRatio * 100.0) / 100.0)
                put("soloMode", clean.soloMode)
                put("muted", clean.muted)
                put("popoutAlwaysOnTop", clean.popoutAlwaysOnTop)
                put("popoutWidthDp", clean.popoutWidthDp)
                put("popoutHeightDp", clean.popoutHeightDp)
                clean.popoutX?.let { put("popoutX", it) }
                clean.popoutY?.let { put("popoutY", it) }
                put("pipWidthDp", clean.pipWidthDp)
                put("pipHeightDp", clean.pipHeightDp)
                clean.pipX?.let { put("pipX", it) }
                clean.pipY?.let { put("pipY", it) }
                put("pipOpacity", kotlin.math.round(clean.pipOpacity * 100.0) / 100.0)
                put("hotkeysEnabled", clean.hotkeysEnabled)
                put("hotkeyMute", clean.hotkeyMute)
                put("hotkeyNextAudio", clean.hotkeyNextAudio)
                put("hotkeyMarker", clean.hotkeyMarker)
                put("hotkeySnapshot", clean.hotkeySnapshot)
                put("hotkeyClickThrough", clean.hotkeyClickThrough)
                clean.danmakuDisplayModeOverride?.let { put("danmakuDisplayModeOverride", it.id) }
                clean.danmakuStyleOverride?.let { overrideStyle ->
                    val wrapper = JSONObject()
                    encodeDanmakuStyle(wrapper, overrideStyle)
                    wrapper.optJSONObject("danmakuStyle")?.let { put("danmakuStyleOverride", it) }
                }
                clean.danmakuFilterOverride?.let { overrideFilter ->
                    val wrapper = JSONObject()
                    encodeDanmakuFilter(wrapper, overrideFilter)
                    wrapper.optJSONObject("danmakuFilter")?.let { put("danmakuFilterOverride", it) }
                }
                if (clean.alertKeywords.isNotEmpty()) {
                    put("alertKeywords", JSONArray(clean.alertKeywords))
                }
                if (clean.tileQualityPresetOverrides.isNotEmpty()) {
                    put(
                        "tileQualityPresetOverrides",
                        JSONObject().apply {
                            clean.tileQualityPresetOverrides.forEach { (id, preset) ->
                                put(id, preset.id)
                            }
                        },
                    )
                }
                if (clean.tileStreamQualityOverrides.isNotEmpty()) {
                    put(
                        "tileStreamQualityOverrides",
                        JSONObject().apply {
                            clean.tileStreamQualityOverrides.forEach { (id, q) ->
                                put(id, q)
                            }
                        },
                    )
                }
                if (clean.danmakuStreamerIds.isNotEmpty()) {
                    put("danmakuStreamerIds", JSONArray(clean.danmakuStreamerIds.toList()))
                }
                if (clean.tileDanmakuModeOverrides.isNotEmpty()) {
                    put(
                        "tileDanmakuModeOverrides",
                        JSONObject().apply {
                            clean.tileDanmakuModeOverrides.forEach { (id, mode) ->
                                put(id, mode.id)
                            }
                        },
                    )
                }
                if (clean.gridSplitRatios.isNotEmpty()) {
                    put(
                        "gridSplitRatios",
                        JSONObject().apply {
                            clean.gridSplitRatios.forEach { (k, ratio) ->
                                put(k, kotlin.math.round(ratio * 1000.0) / 1000.0)
                            }
                        },
                    )
                }
                if (clean.freeformRects.isNotEmpty()) {
                    put(
                        "freeformRects",
                        JSONObject().apply {
                            clean.freeformRects.forEach { (slot, rect) ->
                                put(
                                    slot.toString(),
                                    JSONObject().apply {
                                        put("x", kotlin.math.round(rect.x * 10000.0) / 10000.0)
                                        put("y", kotlin.math.round(rect.y * 10000.0) / 10000.0)
                                        put("w", kotlin.math.round(rect.width * 10000.0) / 10000.0)
                                        put("h", kotlin.math.round(rect.height * 10000.0) / 10000.0)
                                        put("z", rect.zIndex)
                                    },
                                )
                            }
                        },
                    )
                }
                if (clean.tileVolumes.isNotEmpty()) {
                    put(
                        "tileVolumes",
                        JSONObject().apply {
                            clean.tileVolumes.forEach { (id, vol) ->
                                put(id, kotlin.math.round(vol * 100.0) / 100.0)
                            }
                        },
                    )
                }
                if (clean.tileScaleOverrides.isNotEmpty()) {
                    put(
                        "tileScaleOverrides",
                        JSONObject().apply {
                            clean.tileScaleOverrides.forEach { (id, mode) ->
                                put(id, mode.id)
                            }
                        },
                    )
                }
                if (clean.tileVisualTransforms.isNotEmpty()) {
                    put(
                        "tileVisualTransforms",
                        JSONObject().apply {
                            clean.tileVisualTransforms.forEach { (id, vt) ->
                                put(
                                    id,
                                    JSONObject().apply {
                                        put("rot", vt.rotationDegrees)
                                        put("mir", vt.mirrored)
                                        put("zoom", kotlin.math.round(vt.zoom * 100.0) / 100.0)
                                        put("dim", vt.nightDimmed)
                                    },
                                )
                            }
                        },
                    )
                }
                if (clean.scenes.isNotEmpty()) {
                    put(
                        "scenes",
                        JSONArray().apply {
                            clean.scenes.forEach { sc ->
                                put(
                                    JSONObject().apply {
                                        put("id", sc.id)
                                        put("name", sc.name)
                                        put("layout", sc.layout.id)
                                        put("slotStreamerIds", JSONArray(sc.slotStreamerIds))
                                        put("scaleMode", sc.scaleMode.id)
                                        if (sc.tileScaleOverrides.isNotEmpty()) {
                                            put(
                                                "tileScaleOverrides",
                                                JSONObject().apply {
                                                    sc.tileScaleOverrides.forEach { (id, m) -> put(id, m.id) }
                                                },
                                            )
                                        }
                                        if (sc.tileQualityPresetOverrides.isNotEmpty()) {
                                            put(
                                                "tileQualityPresetOverrides",
                                                JSONObject().apply {
                                                    sc.tileQualityPresetOverrides.forEach { (id, p) -> put(id, p.id) }
                                                },
                                            )
                                        }
                                        if (sc.danmakuStreamerIds.isNotEmpty()) {
                                            put("danmakuStreamerIds", JSONArray(sc.danmakuStreamerIds.toList()))
                                        }
                                    },
                                )
                            }
                        },
                    )
                }
            },
        )
    }

    private fun decodeMultiViewPrefs(json: JSONObject?): MultiViewPrefs {
        if (json == null) return MultiViewPrefs()
        val slots = json.optJSONArray("slotStreamerIds")?.let { arr ->
            (0 until arr.length()).map { i -> if (arr.isNull(i)) "" else arr.optString(i, "") }
        }.orEmpty()
        val volumes = LinkedHashMap<String, Float>()
        json.optJSONObject("tileVolumes")?.let { obj ->
            obj.keys().forEach { k ->
                val v = obj.optDouble(k, Double.NaN)
                if (v.isFinite()) volumes[k] = v.toFloat().coerceIn(0f, 1f)
            }
        }
        val scaleOverrides = LinkedHashMap<String, MultiViewScaleMode>()
        json.optJSONObject("tileScaleOverrides")?.let { obj ->
            obj.keys().forEach { k ->
                scaleOverrides[k] = MultiViewScaleMode.fromId(obj.optString(k))
            }
        }
        val visualTransforms = LinkedHashMap<String, MultiViewTileVisualTransform>()
        json.optJSONObject("tileVisualTransforms")?.let { obj ->
            obj.keys().forEach { k ->
                val vt = obj.optJSONObject(k) ?: return@forEach
                visualTransforms[k] = MultiViewTileVisualTransform(
                    rotationDegrees = vt.optInt("rot", 0),
                    mirrored = vt.optBoolean("mir", false),
                    zoom = vt.optDouble("zoom", 1.0).toFloat(),
                    nightDimmed = vt.optBoolean("dim", false),
                ).sanitized()
            }
        }
        val qualityPresetOverrides = LinkedHashMap<String, MultiViewQualityPreset>()
        json.optJSONObject("tileQualityPresetOverrides")?.let { obj ->
            obj.keys().forEach { k ->
                qualityPresetOverrides[k] = MultiViewQualityPreset.fromId(obj.optString(k))
            }
        }
        val streamQualityOverrides = LinkedHashMap<String, Int>()
        json.optJSONObject("tileStreamQualityOverrides")?.let { obj ->
            obj.keys().forEach { k ->
                val q = obj.optInt(k, -1)
                if (q >= 0) streamQualityOverrides[k] = q
            }
        }
        val danmakuStreamerIds = LinkedHashSet<String>()
        json.optJSONArray("danmakuStreamerIds")?.let { arr ->
            for (i in 0 until arr.length()) {
                val id = if (arr.isNull(i)) "" else arr.optString(i, "").trim()
                if (id.isNotEmpty()) danmakuStreamerIds.add(id)
            }
        }
        val danmakuModeOverride = if (json.has("danmakuDisplayModeOverride") && !json.isNull("danmakuDisplayModeOverride")) {
            DanmakuDisplayMode.fromId(json.optString("danmakuDisplayModeOverride"))
        } else {
            null
        }
        val tileDanmakuModes = LinkedHashMap<String, DanmakuDisplayMode>()
        json.optJSONObject("tileDanmakuModeOverrides")?.let { obj ->
            obj.keys().forEach { k ->
                tileDanmakuModes[k] = DanmakuDisplayMode.fromId(obj.optString(k))
            }
        }
        val splitRatios = LinkedHashMap<String, Float>()
        json.optJSONObject("gridSplitRatios")?.let { obj ->
            obj.keys().forEach { k ->
                val v = obj.optDouble(k, Double.NaN)
                if (v.isFinite()) splitRatios[k] = v.toFloat()
            }
        }
        val freeformRects = LinkedHashMap<Int, MultiViewWindowRect>()
        json.optJSONObject("freeformRects")?.let { obj ->
            obj.keys().forEach { k ->
                val slot = k.toIntOrNull() ?: return@forEach
                val r = obj.optJSONObject(k) ?: return@forEach
                val x = r.optDouble("x", Double.NaN).toFloat()
                val y = r.optDouble("y", Double.NaN).toFloat()
                val w = r.optDouble("w", Double.NaN).toFloat()
                val h = r.optDouble("h", Double.NaN).toFloat()
                val z = r.optInt("z", slot)
                if (x.isFinite() && y.isFinite() && w.isFinite() && h.isFinite()) {
                    freeformRects[slot] = MultiViewWindowRect(x, y, w, h, z)
                }
            }
        }
        val scenes = json.optJSONArray("scenes")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { s ->
                    val sSlots = s.optJSONArray("slotStreamerIds")?.let { sa ->
                        (0 until sa.length()).map { j -> if (sa.isNull(j)) "" else sa.optString(j, "") }
                    }.orEmpty()
                    val sScales = LinkedHashMap<String, MultiViewScaleMode>()
                    s.optJSONObject("tileScaleOverrides")?.let { obj ->
                        obj.keys().forEach { k -> sScales[k] = MultiViewScaleMode.fromId(obj.optString(k)) }
                    }
                    val sQuals = LinkedHashMap<String, MultiViewQualityPreset>()
                    s.optJSONObject("tileQualityPresetOverrides")?.let { obj ->
                        obj.keys().forEach { k -> sQuals[k] = MultiViewQualityPreset.fromId(obj.optString(k)) }
                    }
                    val sDm = LinkedHashSet<String>()
                    s.optJSONArray("danmakuStreamerIds")?.let { da ->
                        for (j in 0 until da.length()) {
                            val id = if (da.isNull(j)) "" else da.optString(j, "").trim()
                            if (id.isNotEmpty()) sDm.add(id)
                        }
                    }
                    MultiViewScenePreset(
                        id = s.optString("id"),
                        name = s.optString("name"),
                        layout = MultiViewLayout.fromId(s.optString("layout")),
                        slotStreamerIds = sSlots,
                        scaleMode = MultiViewScaleMode.fromId(s.optString("scaleMode")),
                        tileScaleOverrides = sScales,
                        tileQualityPresetOverrides = sQuals,
                        danmakuStreamerIds = sDm,
                    )
                }
            }
        }.orEmpty()
        val storedVersion = json.optInt("prefsVersion", 1)
        val migratedDirectorCut = if (storedVersion < MultiViewPrefs.CURRENT_PREFS_VERSION) {
            true
        } else {
            json.optBoolean("directorCutMode", true)
        }
        val popoutX = if (json.has("popoutX") && !json.isNull("popoutX")) json.optInt("popoutX") else null
        val popoutY = if (json.has("popoutY") && !json.isNull("popoutY")) json.optInt("popoutY") else null
        val pipX = if (json.has("pipX") && !json.isNull("pipX")) json.optInt("pipX") else null
        val pipY = if (json.has("pipY") && !json.isNull("pipY")) json.optInt("pipY") else null
        val danmakuStyleOverride = json.optJSONObject("danmakuStyleOverride")?.let { decodeDanmakuStyle(it) }
        val danmakuFilterOverride = json.optJSONObject("danmakuFilterOverride")?.let { decodeDanmakuFilter(it) }
        val alertKeywords = decodeStringList(json.optJSONArray("alertKeywords"))
        return MultiViewPrefs(
            prefsVersion = MultiViewPrefs.CURRENT_PREFS_VERSION,
            layout = MultiViewLayout.fromId(json.optString("layout")),
            slotStreamerIds = slots,
            qualityPreset = MultiViewQualityPreset.fromId(json.optString("qualityPreset")),
            tileQualityPresetOverrides = qualityPresetOverrides,
            tileStreamQualityOverrides = streamQualityOverrides,
            scaleMode = MultiViewScaleMode.fromId(json.optString("scaleMode")),
            tileScaleOverrides = scaleOverrides,
            tileVisualTransforms = visualTransforms,
            danmakuStreamerIds = danmakuStreamerIds,
            danmakuDisplayModeOverride = danmakuModeOverride,
            tileDanmakuModeOverrides = tileDanmakuModes,
            danmakuStyleOverride = danmakuStyleOverride,
            danmakuFilterOverride = danmakuFilterOverride,
            alertKeywords = alertKeywords,
            gridSplitRatios = splitRatios,
            freeformRects = freeformRects,
            autoFillLive = json.optBoolean("autoFillLive", false),
            autoReplaceOffline = json.optBoolean("autoReplaceOffline", false),
            directorCutMode = migratedDirectorCut,
            autoFocusOnSurge = json.optBoolean("autoFocusOnSurge", false),
            autoPeakMarkOnSurge = json.optBoolean("autoPeakMarkOnSurge", false),
            autoCatchUpLatency = json.optBoolean("autoCatchUpLatency", false),
            showStreamHealthHud = json.optBoolean("showStreamHealthHud", false),
            audioNormalizeEnabled = json.optBoolean("audioNormalizeEnabled", false),
            multiListenDuckingEnabled = json.optBoolean("multiListenDuckingEnabled", false),
            multiListenDuckRatio = json.optDouble("multiListenDuckRatio", 0.25).toFloat(),
            soloMode = json.optBoolean("soloMode", true),
            muted = json.optBoolean("muted", false),
            tileVolumes = volumes,
            scenes = scenes,
            popoutAlwaysOnTop = json.optBoolean("popoutAlwaysOnTop", false),
            popoutWidthDp = json.optInt("popoutWidthDp", 1200),
            popoutHeightDp = json.optInt("popoutHeightDp", 740),
            popoutX = popoutX,
            popoutY = popoutY,
            pipWidthDp = json.optInt("pipWidthDp", 440),
            pipHeightDp = json.optInt("pipHeightDp", 260),
            pipX = pipX,
            pipY = pipY,
            pipOpacity = json.optDouble("pipOpacity", 0.94).toFloat(),
            hotkeysEnabled = json.optBoolean("hotkeysEnabled", false),
            hotkeyMute = json.optString("hotkeyMute", MultiViewPrefs.DEFAULT_HOTKEY_MUTE),
            hotkeyNextAudio = json.optString("hotkeyNextAudio", MultiViewPrefs.DEFAULT_HOTKEY_NEXT_AUDIO),
            hotkeyMarker = json.optString("hotkeyMarker", MultiViewPrefs.DEFAULT_HOTKEY_MARKER),
            hotkeySnapshot = json.optString("hotkeySnapshot", MultiViewPrefs.DEFAULT_HOTKEY_SNAPSHOT),
            hotkeyClickThrough = json.optString("hotkeyClickThrough", MultiViewPrefs.DEFAULT_HOTKEY_CLICK_THROUGH),
        ).sanitized()
    }
}
