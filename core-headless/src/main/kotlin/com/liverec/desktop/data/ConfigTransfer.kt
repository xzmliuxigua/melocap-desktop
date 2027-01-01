package com.liverec.desktop.data

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 配置的导出与导入。
 */
object ConfigTransfer {

    const val KIND = "liverec-config"
    const val FORMAT_VERSION = 1
    const val MIME = "application/json"

    fun suggestedFileName(nowMillis: Long): String =
        "liverec-config-${stamp(nowMillis)}.json"

    private val SUBTITLE_OVERRIDE_FIELDS = listOf(
        "subtitleAsrModelOverride",
        "subtitleTranslationBackendOverride",
        "subtitleTranslationModelOverride",
        "subtitleTranslationBaseUrlOverride",
        "subtitleSourceLanguageOverride",
        "subtitleTargetLanguageOverride",
        "subtitleDomainStyleOverride",
    )

    fun export(config: MonitorConfig, streamers: List<Streamer>, nowMillis: Long): String =
        JSONObject().apply {
            val exportedConfig = ConfigCodec.encodeConfig(config).apply {
                remove("subtitleExecutablePath")
                remove("subtitleProjectPath")
                remove("subtitlePythonPath")
                remove("recordingRootPath")
                remove("ffmpegPath")
                remove("customPlayerPath")
                remove("autoStartOnBoot")
                // 全局热键、纯内存缓冲策略、媒体库排序与剪辑工作台布局仅保存在本机，不随跨端配置传播。
                remove("replayHotkeyEnabled")
                remove("replayHotkey")
                remove("replayBufferStorageMode")
                remove("libraryRoomOrder")
                remove("clipEditorLayout")
                remove("multiViewPrefs")
                remove("subtitleAsrApiKey")
                remove("subtitleTranslateApiKey")
                optJSONArray("aiProfiles")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.put("customHeaders", "")
                    }
                }
                // 附带手机端兼容别名键，保证跨端双向导出互通
                put("recordSuperChat", config.recordDanmakuSuperChat)
                put("collapseSimilarDanmaku", config.danmakuFilter.collapseDuplicates)
                put("aiActiveProfileId", config.activeAiProfileId)
                put("aiVisionProfileId", config.visionAiProfileId)
            }
            val exportedStreamers = ConfigCodec.encodeStreamers(streamers).apply {
                for (i in 0 until length()) {
                    optJSONObject(i)?.let { item ->
                        item.put("autoConvert", item.optInt("autoConvertToMp4", INHERIT_SWITCH))
                        item.put("recordSuperChat", item.optInt("recordDanmakuSuperChat", INHERIT_SWITCH))
                        // 安全护栏：跨端导出不传播单主播自动投稿开启状态，避免误公开发布录播
                        item.put("autoUploadBilibili", INHERIT_SWITCH)
                    }
                }
            }
            put("kind", KIND)
            put("version", FORMAT_VERSION)
            put("exportedAtMillis", nowMillis)
            put("config", exportedConfig)
            put("streamers", exportedStreamers)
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
        val rcRaw = raw.optJSONObject("replayCleanup")
        val dsRaw = raw.optJSONObject("danmakuStyle")
        val buRaw = raw.optJSONObject("bilibiliUpload")
        val hasSuperChatKey = raw.has("recordDanmakuSuperChat") || raw.has("recordSuperChat") || raw.has("recordSc")
        val importedFilter = raw.optJSONObject("danmakuFilter")
        val resolvedCollapseDuplicates = when {
            importedFilter?.has("collapseDuplicates") == true -> decoded.danmakuFilter.collapseDuplicates
            raw.has("filterDuplicateDanmaku") || raw.has("collapseSimilarDanmaku") -> decoded.filterDuplicateDanmaku
            else -> local.danmakuFilter.collapseDuplicates
        }
        val hasOverrideFields = SUBTITLE_OVERRIDE_FIELDS.any { raw.optString(it).isNotBlank() }
        val rawMigratedLegacyPreset = raw.has("replaySurgeSensitivity") &&
            ((raw.has("replaySurgeCustomEnabled") && !raw.optBoolean("replaySurgeCustomEnabled", false)) ||
                (!raw.has("replaySurgeCustomEnabled") &&
                    !raw.has("replaySurgeWindowSeconds") &&
                    !raw.has("replaySurgeMinBurstCount") &&
                    !raw.has("replaySurgeMinMultiplier")))
        return local.copy(
            pollIntervalSeconds = if (raw.has("pollIntervalSeconds")) decoded.pollIntervalSeconds else local.pollIntervalSeconds,
            maxConcurrentRecordings = if (raw.has("maxConcurrentRecordings")) decoded.maxConcurrentRecordings else local.maxConcurrentRecordings,
            maxConcurrentConversions = if (raw.has("maxConcurrentConversions")) decoded.maxConcurrentConversions else local.maxConcurrentConversions,
            segmentMinutes = if (raw.has("segmentMinutes")) decoded.segmentMinutes else local.segmentMinutes,
            replayDurationSeconds = if (raw.has("replayDurationSeconds")) decoded.replayDurationSeconds else local.replayDurationSeconds,
            replayMaxBufferBytes = if (raw.has("replayMaxBufferBytes")) decoded.replayMaxBufferBytes else local.replayMaxBufferBytes,
            // 本机硬件策略：导入外部配置绝不静默翻转本地纯内存/磁盘缓冲方式。
            replayBufferStorageMode = local.replayBufferStorageMode,
            replayAutoSaveOnDanmakuSurge = if (raw.has("replayAutoSaveOnDanmakuSurge")) decoded.replayAutoSaveOnDanmakuSurge else local.replayAutoSaveOnDanmakuSurge,
            replaySurgeSensitivity = if (raw.has("replaySurgeSensitivity")) decoded.replaySurgeSensitivity else local.replaySurgeSensitivity,
            replaySurgeCooldownSeconds = if (raw.has("replaySurgeCooldownSeconds")) decoded.replaySurgeCooldownSeconds else local.replaySurgeCooldownSeconds,
            replaySurgeCustomEnabled = true,
            replaySurgeWindowSeconds = if (raw.has("replaySurgeWindowSeconds") || rawMigratedLegacyPreset) decoded.replaySurgeWindowSeconds else local.replaySurgeWindowSeconds,
            replaySurgeMinBurstCount = if (raw.has("replaySurgeMinBurstCount") || rawMigratedLegacyPreset) decoded.replaySurgeMinBurstCount else local.replaySurgeMinBurstCount,
            replaySurgeMinMultiplier = if (raw.has("replaySurgeMinMultiplier") || rawMigratedLegacyPreset) decoded.replaySurgeMinMultiplier else local.replaySurgeMinMultiplier,
            replaySurgePreSeconds = if (raw.has("replaySurgePreSeconds")) decoded.replaySurgePreSeconds else local.replaySurgePreSeconds,
            replaySurgePostSeconds = if (raw.has("replaySurgePostSeconds")) decoded.replaySurgePostSeconds else local.replaySurgePostSeconds,
            replaySurgeSmartExtend = if (raw.has("replaySurgeSmartExtend")) decoded.replaySurgeSmartExtend else local.replaySurgeSmartExtend,
            replaySurgeMaxPostSeconds = if (raw.has("replaySurgeMaxPostSeconds")) decoded.replaySurgeMaxPostSeconds else local.replaySurgeMaxPostSeconds,
            replaySurgeSmartScoring = if (raw.has("replaySurgeSmartScoring")) decoded.replaySurgeSmartScoring else local.replaySurgeSmartScoring,
            replaySurgeBitrateLagCompensation = if (raw.has("replaySurgeBitrateLagCompensation")) decoded.replaySurgeBitrateLagCompensation else local.replaySurgeBitrateLagCompensation,
            replaySurgeQuietTailSeconds = if (raw.has("replaySurgeQuietTailSeconds")) decoded.replaySurgeQuietTailSeconds else local.replaySurgeQuietTailSeconds,
            replaySurgeAutoBookmarks = if (raw.has("replaySurgeAutoBookmarks")) decoded.replaySurgeAutoBookmarks else local.replaySurgeAutoBookmarks,
            replayManualIncrementalSave = if (raw.has("replayManualIncrementalSave")) decoded.replayManualIncrementalSave else local.replayManualIncrementalSave,
            replayHotkeyAction = if (raw.has("replayHotkeyAction")) decoded.replayHotkeyAction else local.replayHotkeyAction,
            replayManualForwardPreSeconds = if (raw.has("replayManualForwardPreSeconds") && !raw.isNull("replayManualForwardPreSeconds")) decoded.replayManualForwardPreSeconds else local.replayManualForwardPreSeconds,
            replayManualForwardPostSeconds = if (raw.has("replayManualForwardPostSeconds") && !raw.isNull("replayManualForwardPostSeconds")) decoded.replayManualForwardPostSeconds else local.replayManualForwardPostSeconds,
            replayManualIncrementalOverlapSeconds = if (raw.has("replayManualIncrementalOverlapSeconds") && !raw.isNull("replayManualIncrementalOverlapSeconds")) decoded.replayManualIncrementalOverlapSeconds else local.replayManualIncrementalOverlapSeconds,
            replaySurgeBitrateLagMaxSeconds = if (raw.has("replaySurgeBitrateLagMaxSeconds") && !raw.isNull("replaySurgeBitrateLagMaxSeconds")) decoded.replaySurgeBitrateLagMaxSeconds else local.replaySurgeBitrateLagMaxSeconds,
            recordDanmaku = if (raw.has("recordDanmaku")) decoded.recordDanmaku else local.recordDanmaku,
            autoConvertToMp4 = if (raw.has("autoConvertToMp4")) decoded.autoConvertToMp4 else local.autoConvertToMp4,
            // 安全护栏：绝不从外部配置文件静默开启自动删除源文件或自动清理开关
            deleteSourceAfterConvert = local.deleteSourceAfterConvert,
            recordDanmakuGift = if (raw.has("recordDanmakuGift")) decoded.recordDanmakuGift else local.recordDanmakuGift,
            // 按字段是否存在区分增量导入；显式的 0 元是有效门槛，不能当成缺省值。
            minGiftPriceRmb = if (raw.has("minGiftPriceRmb")) decoded.minGiftPriceRmb else local.minGiftPriceRmb,
            recordDanmakuSuperChat = if (hasSuperChatKey) decoded.recordDanmakuSuperChat else local.recordDanmakuSuperChat,
            filterDuplicateDanmaku = resolvedCollapseDuplicates,
            autoSubtitle = if (raw.has("autoSubtitle")) decoded.autoSubtitle else local.autoSubtitle,
            subtitleModuleEnabled = if (raw.has("subtitleModuleEnabled")) decoded.subtitleModuleEnabled else local.subtitleModuleEnabled,
            subtitleEngineMode = if (raw.has("subtitleEngineMode")) decoded.subtitleEngineMode else local.subtitleEngineMode,
            subtitleAsrApiUrl = if (raw.has("subtitleAsrApiUrl")) decoded.subtitleAsrApiUrl else local.subtitleAsrApiUrl,
            subtitleAsrApiKey = local.subtitleAsrApiKey,
            subtitleAsrModel = if (raw.has("subtitleAsrModel")) decoded.subtitleAsrModel else local.subtitleAsrModel,
            subtitleTranslateApiUrl = if (raw.has("subtitleTranslateApiUrl")) decoded.subtitleTranslateApiUrl else local.subtitleTranslateApiUrl,
            subtitleTranslateApiKey = local.subtitleTranslateApiKey,
            subtitleTranslateModel = if (raw.has("subtitleTranslateModel")) decoded.subtitleTranslateModel else local.subtitleTranslateModel,
            subtitleTargetLanguage = if (raw.has("subtitleTargetLanguage")) decoded.subtitleTargetLanguage else local.subtitleTargetLanguage,
            subtitleModelMode = if (raw.has("subtitleModelMode") || hasOverrideFields) decoded.subtitleModelMode else local.subtitleModelMode,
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
            subtitleRecognizeOnly = if (raw.has("subtitleRecognizeOnly")) decoded.subtitleRecognizeOnly else local.subtitleRecognizeOnly,
            subtitleModel = if (raw.has("subtitleModel")) decoded.subtitleModel else local.subtitleModel,
            subtitleStyle = if (raw.has("subtitleStyle")) decoded.subtitleStyle else local.subtitleStyle,
            danmakuStyle = if (dsRaw != null) {
                local.danmakuStyle.copy(
                    fontScale = if (dsRaw.has("fontScale")) decoded.danmakuStyle.fontScale else local.danmakuStyle.fontScale,
                    opacity = if (dsRaw.has("opacity")) decoded.danmakuStyle.opacity else local.danmakuStyle.opacity,
                    areaRatio = if (dsRaw.has("areaRatio")) decoded.danmakuStyle.areaRatio else local.danmakuStyle.areaRatio,
                    speedFactor = if (dsRaw.has("speedFactor")) decoded.danmakuStyle.speedFactor else local.danmakuStyle.speedFactor,
                    showNormal = if (dsRaw.has("showNormal")) decoded.danmakuStyle.showNormal else local.danmakuStyle.showNormal,
                    showSuperChat = if (dsRaw.has("showSuperChat")) decoded.danmakuStyle.showSuperChat else local.danmakuStyle.showSuperChat,
                    superChatPosX = if (dsRaw.has("superChatPosX")) decoded.danmakuStyle.superChatPosX else local.danmakuStyle.superChatPosX,
                    superChatPosY = if (dsRaw.has("superChatPosY")) decoded.danmakuStyle.superChatPosY else local.danmakuStyle.superChatPosY,
                    superChatScale = if (dsRaw.has("superChatScale")) decoded.danmakuStyle.superChatScale else local.danmakuStyle.superChatScale,
                    offsetMillis = if (dsRaw.has("offsetMillis")) decoded.danmakuStyle.offsetMillis else local.danmakuStyle.offsetMillis,
                    displayMode = if (dsRaw.has("displayMode")) decoded.danmakuStyle.displayMode else local.danmakuStyle.displayMode,
                    chatWidthRatio = if (dsRaw.has("chatWidthRatio")) decoded.danmakuStyle.chatWidthRatio else local.danmakuStyle.chatWidthRatio,
                    chatShowUser = if (dsRaw.has("chatShowUser")) decoded.danmakuStyle.chatShowUser else local.danmakuStyle.chatShowUser,
                    chatFadeTop = if (dsRaw.has("chatFadeTop")) decoded.danmakuStyle.chatFadeTop else local.danmakuStyle.chatFadeTop,
                    chatPosX = if (dsRaw.has("chatPosX")) decoded.danmakuStyle.chatPosX else local.danmakuStyle.chatPosX,
                    chatPosY = if (dsRaw.has("chatPosY")) decoded.danmakuStyle.chatPosY else local.danmakuStyle.chatPosY,
                    chatStyle = if (dsRaw.has("chatStyle")) decoded.danmakuStyle.chatStyle else local.danmakuStyle.chatStyle,
                    chatLayout = if (dsRaw.has("chatLayout")) decoded.danmakuStyle.chatLayout else local.danmakuStyle.chatLayout,
                    chatBgOpacity = if (dsRaw.has("chatBgOpacity")) decoded.danmakuStyle.chatBgOpacity else local.danmakuStyle.chatBgOpacity,
                    chatCornerRadius = if (dsRaw.has("chatCornerRadius")) decoded.danmakuStyle.chatCornerRadius else local.danmakuStyle.chatCornerRadius,
                    chatShowAvatar = if (dsRaw.has("chatShowAvatar")) decoded.danmakuStyle.chatShowAvatar else local.danmakuStyle.chatShowAvatar,
                    chatShowMedal = if (dsRaw.has("chatShowMedal")) decoded.danmakuStyle.chatShowMedal else local.danmakuStyle.chatShowMedal,
                    chatShowGifts = if (dsRaw.has("chatShowGifts")) decoded.danmakuStyle.chatShowGifts else local.danmakuStyle.chatShowGifts,
                    chatLineSpacing = if (dsRaw.has("chatLineSpacing")) decoded.danmakuStyle.chatLineSpacing else local.danmakuStyle.chatLineSpacing,
                    chatMaxLines = if (dsRaw.has("chatMaxLines")) decoded.danmakuStyle.chatMaxLines else local.danmakuStyle.chatMaxLines,
                    chatMaxItems = if (dsRaw.has("chatMaxItems")) decoded.danmakuStyle.chatMaxItems else local.danmakuStyle.chatMaxItems,
                    chatEnterAnim = if (dsRaw.has("chatEnterAnimStyle") || dsRaw.has("chatEnterAnim")) {
                        decoded.danmakuStyle.chatEnterAnim
                    } else {
                        local.danmakuStyle.chatEnterAnim
                    },
                    chatEnterAnimStyle = if (dsRaw.has("chatEnterAnimStyle") || dsRaw.has("chatEnterAnim")) {
                        decoded.danmakuStyle.effectiveChatEnterAnim
                    } else {
                        local.danmakuStyle.effectiveChatEnterAnim
                    },
                ).sanitized()
            } else {
                local.danmakuStyle
            },
            danmakuFilter = if (raw.has("danmakuFilter")) {
                decoded.danmakuFilter.copy(collapseDuplicates = resolvedCollapseDuplicates)
            } else {
                local.danmakuFilter.copy(collapseDuplicates = resolvedCollapseDuplicates)
            },
            cleanup = if (cRaw != null) {
                local.cleanup.copy(
                    enabled = local.cleanup.enabled,
                    maxTotalBytes = if (cRaw.has("maxTotalBytes")) decoded.cleanup.maxTotalBytes else local.cleanup.maxTotalBytes,
                    maxAgeDays = if (cRaw.has("maxAgeDays")) decoded.cleanup.maxAgeDays else local.cleanup.maxAgeDays,
                )
            } else local.cleanup,
            replayCleanup = if (rcRaw != null) {
                local.replayCleanup.copy(
                    // 安全护栏：与普通 cleanup.enabled 一致，绝不从外部配置文件静默翻开本地回放自动清理开关
                    enabled = local.replayCleanup.enabled,
                    maxTotalBytes = if (rcRaw.has("maxTotalBytes")) decoded.replayCleanup.maxTotalBytes else local.replayCleanup.maxTotalBytes,
                    maxAgeDays = if (rcRaw.has("maxAgeDays")) decoded.replayCleanup.maxAgeDays else local.replayCleanup.maxAgeDays,
                    preferKeepHighValue = if (rcRaw.has("preferKeepHighValue")) decoded.replayCleanup.preferKeepHighValue else local.replayCleanup.preferKeepHighValue,
                )
            } else local.replayCleanup,
            // 媒体库卡片排序与剪辑工作台布局属于本机视图习惯，导入配置时保留本地设置。
            sessionDirNameTemplate = if (raw.has("sessionDirNameTemplate") && !raw.isNull("sessionDirNameTemplate")) {
                decoded.sessionDirNameTemplate
            } else {
                local.sessionDirNameTemplate
            },
            exportFileNameTemplate = if (raw.has("exportFileNameTemplate") && !raw.isNull("exportFileNameTemplate")) {
                decoded.exportFileNameTemplate
            } else {
                local.exportFileNameTemplate
            },
            libraryRoomOrder = local.libraryRoomOrder,
            clipEditorLayout = local.clipEditorLayout,
            multiViewPrefs = local.multiViewPrefs,
            bilibiliUpload = if (buRaw != null) {
                local.bilibiliUpload.copy(
                    // 安全护栏：绝不从外部配置文件静默开启自动投稿 B 站开关
                    autoUploadEnabled = local.bilibiliUpload.autoUploadEnabled,
                    copyright = if (buRaw.has("copyright")) decoded.bilibiliUpload.copyright else local.bilibiliUpload.copyright,
                    sourceTemplate = if (buRaw.has("sourceTemplate") && !buRaw.isNull("sourceTemplate")) decoded.bilibiliUpload.sourceTemplate else local.bilibiliUpload.sourceTemplate,
                    tid = if (buRaw.has("tid")) decoded.bilibiliUpload.tid else local.bilibiliUpload.tid,
                    titleTemplate = if (buRaw.has("titleTemplate") && !buRaw.isNull("titleTemplate")) decoded.bilibiliUpload.titleTemplate else local.bilibiliUpload.titleTemplate,
                    tags = if (buRaw.has("tags") && !buRaw.isNull("tags")) decoded.bilibiliUpload.tags else local.bilibiliUpload.tags,
                    descTemplate = if (buRaw.has("descTemplate") && !buRaw.isNull("descTemplate")) decoded.bilibiliUpload.descTemplate else local.bilibiliUpload.descTemplate,
                    line = if (buRaw.has("line") && !buRaw.isNull("line")) decoded.bilibiliUpload.line else local.bilibiliUpload.line,
                    minDurationSeconds = if (buRaw.has("minDurationSeconds")) decoded.bilibiliUpload.minDurationSeconds else local.bilibiliUpload.minDurationSeconds,
                    uploadCover = if (buRaw.has("uploadCover")) decoded.bilibiliUpload.uploadCover else local.bilibiliUpload.uploadCover,
                    versionMode = if (buRaw.has("versionMode") && !buRaw.isNull("versionMode")) decoded.bilibiliUpload.versionMode else local.bilibiliUpload.versionMode,
                    dualPublishMode = if (buRaw.has("dualPublishMode") && !buRaw.isNull("dualPublishMode")) decoded.bilibiliUpload.dualPublishMode else local.bilibiliUpload.dualPublishMode,
                    fallbackToCleanOnBurnFailure = if (buRaw.has("fallbackToCleanOnBurnFailure")) decoded.bilibiliUpload.fallbackToCleanOnBurnFailure else local.bilibiliUpload.fallbackToCleanOnBurnFailure,
                ).sanitized()
            } else {
                local.bilibiliUpload
            },
        ).sanitized()
    }

    fun merge(local: List<Streamer>, incoming: List<Streamer>): MergeOutcome {
        val existing = local.mapTo(HashSet()) { it.sessionKey }
        val added = ArrayList<Streamer>()
        incoming.forEach { streamer ->
            if (existing.add(streamer.sessionKey)) {
                // 安全护栏：导入主播一律重置自动投稿开关为继承全局，防止外部配置静默外发录像
                added += streamer.copy(autoUploadBilibili = INHERIT_SWITCH)
            }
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

data class ImportedConfig(
    val config: MonitorConfig?,
    val streamers: List<Streamer>,
    val rawCount: Int,
    val exportedAtMillis: Long,
    val rawConfig: JSONObject? = null,
) {
    val unreadableCount: Int get() = (rawCount - streamers.size).coerceAtLeast(0)
}

data class MergeOutcome(
    val streamers: List<Streamer>,
    val added: Int,
    val duplicates: Int,
) {
    val localCount: Int get() = streamers.size - added
}
