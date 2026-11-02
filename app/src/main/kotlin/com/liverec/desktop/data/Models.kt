package com.liverec.desktop.data

import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.platform.QUALITY_AUTO
import java.io.File

const val SEGMENT_INHERIT = -1
const val DANMAKU_INHERIT = -1
const val DANMAKU_OFF = 0
const val DANMAKU_ON = 1

/** 房间级开关的「跟随全局」哨兵值。 */
const val INHERIT_SWITCH = -1
const val SWITCH_OFF = 0
const val SWITCH_ON = 1

data class Streamer(
    val id: String,
    val platform: PlatformId,
    val roomInput: String,
    val roomId: String,
    val displayName: String = "",
    val enabled: Boolean = true,
    val addedAtMillis: Long = System.currentTimeMillis(),
    val lastLiveAtMillis: Long = 0L,
    val lastLiveStartAtMillis: Long = 0L,
    val lastRecordedAtMillis: Long = 0L,
    val quality: Int = QUALITY_AUTO,
    val segmentMinutes: Int = SEGMENT_INHERIT,
    val autoRecord: Boolean = true,
    val recordDanmaku: Int = DANMAKU_INHERIT,
    /** 录完自动转封装 MP4；INHERIT_SWITCH = 跟随全局。 */
    val autoConvertToMp4: Int = INHERIT_SWITCH,
    /** 转封装后删掉 FLV 源分段；INHERIT_SWITCH = 跟随全局。 */
    val deleteSourceAfterConvert: Int = INHERIT_SWITCH,
    /** 录制期自动字幕；INHERIT_SWITCH = 跟随全局。 */
    val autoSubtitle: Int = INHERIT_SWITCH,
    /** 字幕是否顺带翻译；INHERIT_SWITCH = 跟随全局。 */
    val subtitleTranslate: Int = INHERIT_SWITCH,
    /** 识别引擎；空串 = 跟随全局。 */
    val subtitleEngine: String = "",
    /** 识别语言；空串 = 跟随全局。 */
    val subtitleLanguage: String = "",
    /** 礼物录制；INHERIT_SWITCH = 跟随全局。 */
    val recordDanmakuGift: Int = INHERIT_SWITCH,
    /** 醒目留言录制；INHERIT_SWITCH = 跟随全局。 */
    val recordDanmakuSuperChat: Int = INHERIT_SWITCH,
    /** 豁免自动清理策略，永久保留本主播录像。 */
    val keepForever: Boolean = false,
) {
    val label: String get() = displayName.ifBlank { roomId }
    val recordName: String? get() = displayName.takeIf { it.isNotBlank() }
    val sessionKey: String get() = "${platform.key}:$roomId"

    fun sanitized(): Streamer = copy(
        quality = sanitizeQuality(platform, quality),
        segmentMinutes = sanitizePerRoomSegmentMinutes(segmentMinutes),
        recordDanmaku = sanitizePerRoomRecordDanmaku(recordDanmaku),
        autoConvertToMp4 = sanitizePerRoomSwitch(autoConvertToMp4),
        deleteSourceAfterConvert = sanitizePerRoomSwitch(deleteSourceAfterConvert),
        autoSubtitle = sanitizePerRoomSwitch(autoSubtitle),
        subtitleTranslate = sanitizePerRoomSwitch(subtitleTranslate),
        subtitleEngine = sanitizePerRoomSubtitleEngine(subtitleEngine),
        subtitleLanguage = sanitizePerRoomSubtitleLanguage(subtitleLanguage),
        recordDanmakuGift = sanitizePerRoomSwitch(recordDanmakuGift),
        recordDanmakuSuperChat = sanitizePerRoomSwitch(recordDanmakuSuperChat),
        keepForever = keepForever,
    )
}

internal fun sanitizeQuality(platform: PlatformId, quality: Int): Int {
    if (quality == QUALITY_AUTO) return QUALITY_AUTO
    val known = Platforms.get(platform).qualityOptions.any { it.code == quality }
    return if (known) quality else QUALITY_AUTO
}

data class CleanupPolicy(
    val enabled: Boolean = false,
    val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
    val maxAgeDays: Int = 0,
) {
    val effective: Boolean get() = enabled && (maxTotalBytes > 0 || maxAgeDays > 0)

    companion object {
        const val GB = 1024L * 1024 * 1024
        const val DEFAULT_MAX_TOTAL_BYTES = 50L * GB

        val SIZE_CHOICES = listOf(10L * GB, 20L * GB, 50L * GB, 100L * GB, 0L)
        val AGE_CHOICES = listOf(0, 3, 7, 30, 90)

        val DEFAULT = CleanupPolicy()
    }
}

data class MonitorConfig(
    val monitoringEnabled: Boolean = true,
    val pollIntervalSeconds: Int = DEFAULT_POLL_SECONDS,
    val maxConcurrentRecordings: Int = DEFAULT_MAX_CONCURRENT_RECORDINGS,
    val autoStartOnBoot: Boolean = false,
    val cleanup: CleanupPolicy = CleanupPolicy.DEFAULT,
    val autoConvertToMp4: Boolean = true,
    val deleteSourceAfterConvert: Boolean = false,
    val segmentMinutes: Int = DEFAULT_SEGMENT_MINUTES,
    val recordDanmaku: Boolean = true,
    val maxConcurrentConversions: Int = DEFAULT_MAX_CONCURRENT_CONVERSIONS,

    // 桌面端专属配置
    val recordingRootPath: String = defaultRecordingRoot(),
    val minimizeToTrayOnClose: Boolean = true,
    val desktopNotificationOnLive: Boolean = true,
    val ffmpegPath: String = defaultFfmpegPath(),
    val hardwareAcceleration: String = "auto", // auto, nvenc, qsv, amf, none
    val customPlayerPath: String = "", // 自定义播放器路径（如 PotPlayer、VLC），为空时自动探测
    val autoLoadDanmaku: Boolean = true, // 播放时是否自动挂载 ASS 弹幕字幕
    val preventSleepWhileRecording: Boolean = true, // 录制期间阻止系统睡眠/屏幕息屏
    val themeMode: String = "dark", // 界面视觉风格：dark (方案A 剪映暗黑风), light (方案B macOS磨砂白)

    // 录制期自动字幕（依赖本机西瓜翻译）
    val autoSubtitle: Boolean = false, // 默认关：识别占 CPU，由用户显式打开
    val subtitleEngine: String = "local_sensevoice", // local_sensevoice | generic_openai(Whisper)
    val subtitleTranslate: Boolean = false, // 识别后是否顺带翻译
    val subtitleSourceLanguage: String = "", // 空 = 用翻译器配置

    // 全局字幕样式偏好
    val subtitleSizeIndex: Int = 1,
    val subtitleColorIndex: Int = 0,
    val subtitleBgIndex: Int = 0,
    val subtitlePositionIndex: Int = 0,

    // 弹幕录制高级偏好
    val recordDanmakuGift: Boolean = false, // 礼物录制（默认关，避免小礼物刷屏）
    val minGiftPriceRmb: Int = 1,           // 最低礼物价值门槛（元）
    val recordDanmakuSuperChat: Boolean = true, // 醒目留言录制（默认开）
    val filterDuplicateDanmaku: Boolean = true, // 重复弹幕折叠去重

    // AI 爆点分析（多套配置，可切换不同厂商）
    val aiProfiles: List<AiProfile> = listOf(AiProfile.default()),
    val aiActiveProfileId: String = "",
    /**
     * 旧版单套字段，仅供升级迁移使用。
     *
     * 为什么不直接删：用户的 `monitor.json` 里可能还存着一套
     * 已填好的 URL / 模型，直接丢掉会让他重填一次。
     * 读取时若 `aiProfiles` 缺失而旧字段有值，就地升级成一套配置。
     */
    val aiBaseUrl: String = "https://api.deepseek.com/v1",
    val aiModel: String = "deepseek-chat",
) {
    /** 当前生效的配置。`aiActiveProfileId` 为空或指向已删除的 id 时，回退到第一套。 */
    val activeAiProfile: AiProfile?
        get() = aiProfiles.firstOrNull { it.id == aiActiveProfileId } ?: aiProfiles.firstOrNull()

    val subtitleStyle: com.liverec.desktop.translate.SubtitleStyle
        get() = com.liverec.desktop.translate.SubtitleStyle(
            sizeIndex = subtitleSizeIndex,
            colorIndex = subtitleColorIndex,
            bgIndex = subtitleBgIndex,
            positionIndex = subtitlePositionIndex,
        )

    fun withSubtitleStyle(style: com.liverec.desktop.translate.SubtitleStyle): MonitorConfig = copy(
        subtitleSizeIndex = style.sizeIndex,
        subtitleColorIndex = style.colorIndex,
        subtitleBgIndex = style.bgIndex,
        subtitlePositionIndex = style.positionIndex,
    )

    fun sanitized(): MonitorConfig = copy(
        pollIntervalSeconds = pollIntervalSeconds.coerceIn(MIN_POLL_SECONDS, MAX_POLL_SECONDS),
        maxConcurrentRecordings = maxConcurrentRecordings.coerceIn(1, MAX_CONCURRENT_LIMIT),
        maxConcurrentConversions = maxConcurrentConversions.coerceIn(1, MAX_CONVERSION_CONCURRENT_LIMIT),
        segmentMinutes = sanitizeSegmentMinutes(segmentMinutes),
        cleanup = cleanup.copy(
            maxTotalBytes = cleanup.maxTotalBytes.coerceAtLeast(0L),
            maxAgeDays = cleanup.maxAgeDays.coerceAtLeast(0),
        ),
        aiProfiles = aiProfiles.ifEmpty { listOf(AiProfile.default()) }.map { it.sanitized() },
        aiActiveProfileId = aiActiveProfileId.let { id ->
            if (aiProfiles.any { it.id == id }) id else aiProfiles.firstOrNull()?.id.orEmpty()
        },
    )

    companion object {
        const val MIN_POLL_SECONDS = 10
        const val MAX_POLL_SECONDS = 1800
        const val DEFAULT_POLL_SECONDS = 30

        const val MAX_CONCURRENT_LIMIT = 10
        const val DEFAULT_MAX_CONCURRENT_RECORDINGS = 3

        const val MAX_CONVERSION_CONCURRENT_LIMIT = 5
        const val DEFAULT_MAX_CONCURRENT_CONVERSIONS = 2

        const val MIN_SEGMENT_MINUTES = 5
        const val MAX_SEGMENT_MINUTES = 240
        const val DEFAULT_SEGMENT_MINUTES = 30

        val SEGMENT_MINUTE_CHOICES = listOf(5, 10, 30, 60, 120)

        fun defaultRecordingRoot(): String {
            val userHome = System.getProperty("user.home") ?: "C:"
            return File(userHome, "LiveRecRecordings").absolutePath
        }

        fun defaultFfmpegPath(): String {
            val candidate = File("""C:\ffmpeg\ffmpeg-8.1.2-essentials_build\bin\ffmpeg.exe""")
            return if (candidate.exists()) candidate.absolutePath else "ffmpeg"
        }
    }
}

internal fun sanitizeSegmentMinutes(minutes: Int): Int =
    minutes.coerceIn(MonitorConfig.MIN_SEGMENT_MINUTES, MonitorConfig.MAX_SEGMENT_MINUTES)

internal fun sanitizePerRoomSegmentMinutes(minutes: Int): Int =
    if (minutes == SEGMENT_INHERIT) SEGMENT_INHERIT else sanitizeSegmentMinutes(minutes)

internal fun effectiveSegmentMinutes(perRoom: Int, global: Int): Int =
    sanitizeSegmentMinutes(if (perRoom == SEGMENT_INHERIT) global else perRoom)

internal fun resolveSegmentMillis(minutes: Int): Long =
    sanitizeSegmentMinutes(minutes).toLong() * 60_000L

internal fun sanitizePerRoomRecordDanmaku(value: Int): Int = when (value) {
    DANMAKU_INHERIT -> DANMAKU_INHERIT
    DANMAKU_OFF -> DANMAKU_OFF
    else -> DANMAKU_ON
}

internal fun effectiveRecordDanmaku(perRoom: Int, global: Boolean): Boolean =
    when (val room = sanitizePerRoomRecordDanmaku(perRoom)) {
        DANMAKU_INHERIT -> global
        else -> room == DANMAKU_ON
    }

internal fun sanitizePerRoomSwitch(value: Int): Int = when (value) {
    SWITCH_OFF -> SWITCH_OFF
    SWITCH_ON -> SWITCH_ON
    else -> INHERIT_SWITCH
}

/** 房间级开关的生效值：房间没设就跟全局。 */
internal fun effectiveSwitch(perRoom: Int, global: Boolean): Boolean =
    when (sanitizePerRoomSwitch(perRoom)) {
        SWITCH_ON -> true
        SWITCH_OFF -> false
        else -> global
    }

/** 空字符串表示跟随全局；其余只允许两个已知引擎。 */
internal fun sanitizePerRoomSubtitleEngine(value: String): String = when (value.trim()) {
    "local_sensevoice", "generic_openai" -> value.trim()
    else -> ""
}

internal fun effectiveSubtitleEngine(perRoom: String, global: String): String =
    sanitizePerRoomSubtitleEngine(perRoom).ifEmpty { global }

/** 空字符串表示跟随全局；其余只允许已知语言代码。 */
internal fun sanitizePerRoomSubtitleLanguage(value: String): String = when (val trimmed = value.trim()) {
    "auto", "zh", "en", "ja", "ko", "yue" -> trimmed
    else -> ""
}

internal fun effectiveSubtitleLanguage(perRoom: String, global: String): String =
    sanitizePerRoomSubtitleLanguage(perRoom).ifEmpty { global }

