package com.liverec.desktop.data

import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.platform.QUALITY_AUTO
import org.json.JSONArray
import org.json.JSONObject

/**
 * 配置的 JSON 编解码。
 */
internal object ConfigCodec {

    // ------------------------------------------------------------------ 配置

    fun encodeConfig(config: MonitorConfig): JSONObject = JSONObject().apply {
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
        put("autoSubtitle", config.autoSubtitle)
        put("subtitleEngine", config.subtitleEngine)
        put("subtitleTranslate", config.subtitleTranslate)
        put("subtitleSourceLanguage", config.subtitleSourceLanguage)
        put("subtitleSizeIndex", config.subtitleSizeIndex)
        put("subtitleColorIndex", config.subtitleColorIndex)
        put("subtitleBgIndex", config.subtitleBgIndex)
        put("subtitlePositionIndex", config.subtitlePositionIndex)
        put("recordDanmakuGift", config.recordDanmakuGift)
        put("minGiftPriceRmb", config.minGiftPriceRmb)
        put("recordDanmakuSuperChat", config.recordDanmakuSuperChat)
        put("filterDuplicateDanmaku", config.filterDuplicateDanmaku)
        put("aiBaseUrl", config.aiBaseUrl)
        put("aiModel", config.aiModel)
        put("aiActiveProfileId", config.aiActiveProfileId)
        put(
            "aiProfiles",
            JSONArray().apply {
                config.aiProfiles.forEach { p ->
                    put(
                        JSONObject().apply {
                            put("id", p.id)
                            put("name", p.name)
                            put("protocol", p.protocol.key)
                            put("baseUrl", p.baseUrl)
                            put("model", p.model)
                            put("customHeaders", p.customHeaders)
                            put("localNoKey", p.localNoKey)
                        },
                    )
                }
            },
        )
    }

    fun decodeConfig(json: JSONObject) = MonitorConfig(
        monitoringEnabled = json.optBoolean("monitoringEnabled", false),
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
        autoSubtitle = json.optBoolean("autoSubtitle", false),
        subtitleEngine = json.optString("subtitleEngine", "local_sensevoice"),
        subtitleTranslate = json.optBoolean("subtitleTranslate", false),
        subtitleSourceLanguage = json.optString("subtitleSourceLanguage", ""),
        subtitleSizeIndex = json.optInt("subtitleSizeIndex", 1),
        subtitleColorIndex = json.optInt("subtitleColorIndex", 0),
        subtitleBgIndex = json.optInt("subtitleBgIndex", 0),
        subtitlePositionIndex = json.optInt("subtitlePositionIndex", 0),
        recordDanmakuGift = json.optBoolean("recordDanmakuGift", false),
        minGiftPriceRmb = json.optInt("minGiftPriceRmb", 1),
        recordDanmakuSuperChat = json.optBoolean("recordDanmakuSuperChat", true),
        filterDuplicateDanmaku = json.optBoolean("filterDuplicateDanmaku", true),
        aiProfiles = decodeAiProfiles(json),
        aiActiveProfileId = json.optString("aiActiveProfileId", ""),
        aiBaseUrl = json.optString("aiBaseUrl", "https://api.deepseek.com/v1"),
        aiModel = json.optString("aiModel", "deepseek-chat"),
    ).sanitized()

    /**
     * 读多套 AI 配置，并把旧版单套字段迁移过来。
     *
     * `optString(key, 默认值)` 遇到**已存在的空串**会返回空串，默认值不生效。
     * 旧版曾因此把空值一直粘在配置里，导致请求发出去模型名是空的。
     * 这里统一在 [AiProfile.sanitized] 里兑底。
     */
    private fun decodeAiProfiles(json: JSONObject): List<AiProfile> {
        val array = json.optJSONArray("aiProfiles")
        if (array != null) {
            val parsed = buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim().ifBlank { java.util.UUID.randomUUID().toString() }
                    add(
                        AiProfile(
                            id = id,
                            name = obj.optString("name"),
                            protocol = AiProtocol.fromKey(obj.optString("protocol")),
                            baseUrl = obj.optString("baseUrl"),
                            model = obj.optString("model"),
                            customHeaders = obj.optString("customHeaders"),
                            localNoKey = obj.optBoolean("localNoKey", false),
                        ),
                    )
                }
            }
            if (parsed.isNotEmpty()) return parsed
        }

        // 旧版单套字段：有任一非空就升级成一套配置，不让用户重填。
        val legacyUrl = json.optString("aiBaseUrl").trim()
        val legacyModel = json.optString("aiModel").trim()
        if (legacyUrl.isNotEmpty() || legacyModel.isNotEmpty()) {
            return listOf(
                AiProfile.default().copy(
                    name = "旧版配置",
                    baseUrl = legacyUrl.ifEmpty { AiProfile.DEFAULT_BASE_URL },
                    model = legacyModel.ifEmpty { AiProfile.DEFAULT_MODEL },
                ),
            )
        }
        return listOf(AiProfile.default())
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
        put("autoSubtitle", streamer.autoSubtitle)
        put("subtitleTranslate", streamer.subtitleTranslate)
        put("subtitleEngine", streamer.subtitleEngine)
        put("subtitleLanguage", streamer.subtitleLanguage)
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
            autoSubtitle = json.optInt("autoSubtitle", INHERIT_SWITCH),
            subtitleTranslate = json.optInt("subtitleTranslate", INHERIT_SWITCH),
            subtitleEngine = json.optString("subtitleEngine", ""),
            subtitleLanguage = json.optString("subtitleLanguage", ""),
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
