package com.liverec.desktop.data

import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.platform.Platforms
import com.liverec.desktop.platform.QUALITY_AUTO
import java.io.File
import java.util.Locale

const val SEGMENT_INHERIT = -1
const val SEGMENT_NEVER = -2
const val DANMAKU_INHERIT = -1
const val DANMAKU_OFF = 0
const val DANMAKU_ON = 1
const val REPLAY_DURATION_INHERIT = -1

/** 房间级开关的「跟随全局」哨兵值。 */
const val INHERIT_SWITCH = -1
const val SWITCH_OFF = 0
const val SWITCH_ON = 1

data class PerRoomSurgePolicy(
    val autoSave: Int = INHERIT_SWITCH,
    val customEnabled: Boolean = false,
    val params: ReplaySurgeParams = ReplaySurgeParams(),
) {
    fun sanitized(): PerRoomSurgePolicy = copy(
        autoSave = sanitizePerRoomSwitch(autoSave),
        params = params.sanitized(),
    )

    fun effectiveAutoSave(globalEnabled: Boolean): Boolean =
        effectiveSwitch(autoSave, globalEnabled)

    fun effectiveParams(globalParams: ReplaySurgeParams): ReplaySurgeParams =
        if (customEnabled) params.sanitized() else globalParams.sanitized()
}

data class ReplaySurgeParams(
    val windowSeconds: Int = DEFAULT_WINDOW_SECONDS,
    val minBurstCount: Int = DEFAULT_MIN_BURST_COUNT,
    val minMultiplier: Double = DEFAULT_MIN_MULTIPLIER,
) {
    fun sanitized(): ReplaySurgeParams = copy(
        windowSeconds = sanitizeReplaySurgeWindowSeconds(windowSeconds),
        minBurstCount = sanitizeReplaySurgeMinBurstCount(minBurstCount),
        minMultiplier = sanitizeReplaySurgeMinMultiplier(minMultiplier),
    )

    companion object {
        const val MIN_WINDOW_SECONDS = 3
        const val MAX_WINDOW_SECONDS = 15
        const val DEFAULT_WINDOW_SECONDS = 5

        const val MIN_BURST_COUNT = 3
        const val MAX_BURST_COUNT = 50
        const val DEFAULT_MIN_BURST_COUNT = 8

        const val MIN_MULTIPLIER = 1.2
        const val MAX_MULTIPLIER = 6.0
        const val DEFAULT_MIN_MULTIPLIER = 2.5
    }
}

enum class ReplaySurgeSensitivity(
    val id: String,
    val displayName: String,
    val description: String,
    val defaultParams: ReplaySurgeParams,
) {
    HIGH(
        "high",
        "高灵敏",
        "更快捕捉小型弹幕刷屏，适合冷清或慢节奏直播间",
        ReplaySurgeParams(
            windowSeconds = 5,
            minBurstCount = 6,
            minMultiplier = 2.0,
        ),
    ),
    BALANCED(
        "balanced",
        "标准",
        "兼顾冷清与热闹房间，避免零星发言误触发",
        ReplaySurgeParams(
            windowSeconds = 5,
            minBurstCount = 8,
            minMultiplier = 2.5,
        ),
    ),
    LOW(
        "low",
        "高门槛",
        "仅在明显刷屏爆梗时自动保存，适合高人气热闹直播间",
        ReplaySurgeParams(
            windowSeconds = 5,
            minBurstCount = 14,
            minMultiplier = 3.2,
        ),
    );

    companion object {
        val DEFAULT = BALANCED

        fun fromId(id: String?): ReplaySurgeSensitivity =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: DEFAULT
    }
}

enum class ReplayBufferStorageMode(val id: String, val displayName: String) {
    DISK("disk", "磁盘缓存"),
    RAM("ram", "纯内存（零写盘）");

    companion object {
        val DEFAULT = DISK

        fun fromId(id: String?): ReplayBufferStorageMode =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: DEFAULT
    }
}

enum class ReplayHotkeyAction(
    val id: String,
    val displayName: String,
    val description: String,
) {
    INSTANT_BACKTRACK(
        "backtrack",
        "即时回溯",
        "按下热键立即保存刚过去的回溯片段（支持增量接续防重叠）",
    ),
    FORWARD_CAPTURE(
        "forward",
        "前瞻抓拍",
        "按下热键存下当前回溯缓冲，并继续往后多录设定时长",
    );

    companion object {
        val DEFAULT = INSTANT_BACKTRACK

        fun fromId(id: String?): ReplayHotkeyAction =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: DEFAULT
    }
}

enum class LiveTriggerMode(val id: String, val displayName: String) {
    FULL_RECORD("full_record", "自动完整录制"),
    INSTANT_REPLAY("instant_replay", "即时回放缓冲"),
    WATCH_ONLY("watch_only", "仅检测提醒");

    companion object {
        fun fromId(id: String?): LiveTriggerMode? =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) }
    }
}

data class SkippedLiveSession(
    val skippedAtMillis: Long,
    val liveStartAtMillis: Long = 0L,
    val liveSessionId: String? = null,
    val offlineSinceMillis: Long = 0L,
)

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
    /** 录完/转完自动投稿 B 站；INHERIT_SWITCH = 跟随全局。 */
    val autoUploadBilibili: Int = INHERIT_SWITCH,
    /** 礼物录制；INHERIT_SWITCH = 跟随全局。 */
    val recordDanmakuGift: Int = INHERIT_SWITCH,
    /** 醒目留言录制；INHERIT_SWITCH = 跟随全局。 */
    val recordDanmakuSuperChat: Int = INHERIT_SWITCH,
    /** 豁免自动清理策略，永久保留本主播录像。 */
    val keepForever: Boolean = false,
    val liveMode: LiveTriggerMode = if (autoRecord) LiveTriggerMode.FULL_RECORD else LiveTriggerMode.WATCH_ONLY,
    val replayDurationSeconds: Int = REPLAY_DURATION_INHERIT,
    /** 单主播弹幕激增自动抓拍开关；INHERIT_SWITCH = 跟随全局。 */
    val replayAutoSaveOnSurge: Int = INHERIT_SWITCH,
    /** 单主播是否使用独立触发灵敏度；false = 跟随全局默认。 */
    val replaySurgeCustomEnabled: Boolean = false,
    val replaySurgeWindowSeconds: Int = ReplaySurgeParams.DEFAULT_WINDOW_SECONDS,
    val replaySurgeMinBurstCount: Int = ReplaySurgeParams.DEFAULT_MIN_BURST_COUNT,
    val replaySurgeMinMultiplier: Double = ReplaySurgeParams.DEFAULT_MIN_MULTIPLIER,
) {
    val label: String get() = displayName.ifBlank { roomId }
    val recordName: String? get() = displayName.takeIf { it.isNotBlank() }
    val sessionKey: String get() = "${platform.key}:$roomId"
    val isInstantReplay: Boolean get() = liveMode == LiveTriggerMode.INSTANT_REPLAY

    fun replaySurgePolicy(): PerRoomSurgePolicy = PerRoomSurgePolicy(
        autoSave = replayAutoSaveOnSurge,
        customEnabled = replaySurgeCustomEnabled,
        params = ReplaySurgeParams(
            windowSeconds = replaySurgeWindowSeconds,
            minBurstCount = replaySurgeMinBurstCount,
            minMultiplier = replaySurgeMinMultiplier,
        ),
    ).sanitized()

    fun effectiveReplayAutoSaveOnSurge(globalEnabled: Boolean): Boolean =
        replaySurgePolicy().effectiveAutoSave(globalEnabled)

    fun effectiveReplaySurgeParams(globalParams: ReplaySurgeParams): ReplaySurgeParams =
        replaySurgePolicy().effectiveParams(globalParams)

    fun withLiveMode(mode: LiveTriggerMode): Streamer =
        copy(liveMode = mode, autoRecord = mode == LiveTriggerMode.FULL_RECORD)

    fun sanitized(): Streamer = copy(
        // 兼容旧调用 copy(autoRecord = ...)：非回放模式以旧开关为准，新调用用 withLiveMode 同步两者。
        liveMode = when {
            isInstantReplay -> LiveTriggerMode.INSTANT_REPLAY
            autoRecord -> LiveTriggerMode.FULL_RECORD
            else -> LiveTriggerMode.WATCH_ONLY
        },
        autoRecord = !isInstantReplay && autoRecord,
        replayDurationSeconds = sanitizePerRoomReplayDurationSeconds(replayDurationSeconds),
        replayAutoSaveOnSurge = sanitizePerRoomSwitch(replayAutoSaveOnSurge),
        replaySurgeWindowSeconds = sanitizeReplaySurgeWindowSeconds(replaySurgeWindowSeconds),
        replaySurgeMinBurstCount = sanitizeReplaySurgeMinBurstCount(replaySurgeMinBurstCount),
        replaySurgeMinMultiplier = sanitizeReplaySurgeMinMultiplier(replaySurgeMinMultiplier),
        quality = sanitizeQuality(platform, quality),
        segmentMinutes = sanitizePerRoomSegmentMinutes(segmentMinutes),
        recordDanmaku = sanitizePerRoomRecordDanmaku(recordDanmaku),
        autoConvertToMp4 = sanitizePerRoomSwitch(autoConvertToMp4),
        deleteSourceAfterConvert = sanitizePerRoomSwitch(deleteSourceAfterConvert),
        autoUploadBilibili = sanitizePerRoomSwitch(autoUploadBilibili),
        recordDanmakuGift = sanitizePerRoomSwitch(recordDanmakuGift),
        recordDanmakuSuperChat = sanitizePerRoomSwitch(recordDanmakuSuperChat),
        keepForever = keepForever,
    )
}

fun sanitizeQuality(platform: PlatformId, quality: Int): Int {
    if (quality == QUALITY_AUTO) return QUALITY_AUTO
    val known = Platforms.get(platform).qualityOptions.any { it.code == quality }
    return if (known) quality else QUALITY_AUTO
}

enum class SubtitleAlign(val id: String) {
    CENTER("center"),
    LEFT("left"),
    RIGHT("right");

    companion object {
        fun fromId(id: String): SubtitleAlign =
            entries.firstOrNull { it.id == id } ?: CENTER
    }
}

/**
 * 字幕视觉微调样式（与移动端 `SubtitleStyleConfig` 逐字段对齐）。
 */
data class SubtitleStyleConfig(
    val posYPercent: Int = 80,
    val alignMode: SubtitleAlign = SubtitleAlign.CENTER,
    val fontSizeSp: Int = 16,
    val textColorArgb: Long = 0xFFFFFFFFL,
    val bgOpacityPercent: Int = 65,
    val hasShadow: Boolean = true,
    val posXPercent: Float? = null,
    val fancyPresetId: String = "classic",
    val karaokeMode: String = "off",
    val highlightColorArgb: Long = 0xFFFFD600L,
) {
    fun sanitized(): SubtitleStyleConfig = copy(
        posXPercent = posXPercent?.takeIf { it.isFinite() }?.coerceIn(0f, 100f),
        posYPercent = posYPercent.coerceIn(0, 100),
        fontSizeSp = fontSizeSp.coerceIn(12, 28),
        bgOpacityPercent = bgOpacityPercent.coerceIn(0, 100),
        fancyPresetId = fancyPresetId.trim().lowercase().ifEmpty { "classic" },
        karaokeMode = when (karaokeMode.trim().lowercase()) {
            "sweep", "word_pop" -> karaokeMode.trim().lowercase()
            else -> "off"
        },
    )
}

/**
 * 弹幕呈现形式：
 * - SCROLLING：传统顶部横向滚动弹幕（ASS 字幕与播放器传统模式默认）。
 * - CHAT_STREAM：画面右侧透明悬浮聊天流（彩色昵称 + 粗体描边正文自底向上滚动、顶部渐隐）。
 */
enum class DanmakuDisplayMode(val id: String) {
    SCROLLING("scrolling"),
    CHAT_STREAM("chat_stream"),
    ;

    companion object {
        fun fromId(raw: String?): DanmakuDisplayMode =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: SCROLLING
    }
}

/**
 * 右侧悬浮聊天流视觉外观风格：
 * - BUBBLE：磨砂圆角气泡（每条消息独立自适应半透明深底 + 极细高光微边框）。
 * - PANEL：统一毛玻璃面板（整个聊天区域共用柔和深色容器底板，内部消息整洁直排）。
 * - MINIMAL：无底框极简描边（纯透明背景 + 高对比描边）。
 */
enum class DanmakuChatStyle(val id: String, val label: String) {
    BUBBLE("bubble", "磨砂气泡"),
    PANEL("panel", "统一面板"),
    MINIMAL("minimal", "无框极简"),
    ;

    companion object {
        fun fromId(raw: String?): DanmakuChatStyle =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: BUBBLE
    }
}

/**
 * 右侧悬浮聊天流排版模式：
 * - STACKED：双行舒适（头像对齐顶部，上行勋章+昵称，下行正文与表情）。
 * - COMPACT：同行紧凑（小号头像 + 勋章 + 彩色昵称与正文紧贴同行混排）。
 */
enum class DanmakuChatLayoutMode(val id: String, val label: String) {
    STACKED("stacked", "双行舒适"),
    COMPACT("compact", "同行紧凑"),
    ;

    companion object {
        fun fromId(raw: String?): DanmakuChatLayoutMode =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: STACKED
    }
}

/**
 * 右侧悬浮聊天流新消息出场动效类型（实时预览与 Skia 硬压制共用同一套帧曲线）。
 */
enum class DanmakuChatEnterAnim(val id: String, val label: String) {
    NONE("none", "关闭"),
    SLIDE_UP("slide_up", "上推淡入"),
    SLIDE_RIGHT("slide_right", "右侧滑入"),
    FADE("fade", "柔和淡入"),
    POP("pop", "轻弹缩放"),
    SPRING_UP("spring_up", "弹性上浮"),
    ;

    companion object {
        fun fromId(raw: String?): DanmakuChatEnterAnim? =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) }
    }
}

/**
 * 醒目留言（SC）四角快捷定位预设。
 */
enum class SuperChatCornerPreset(val id: String, val label: String) {
    BOTTOM_LEFT("bottom_left", "左下"),
    TOP_LEFT("top_left", "左上"),
    TOP_RIGHT("top_right", "右上"),
    BOTTOM_RIGHT("bottom_right", "右下"),
}

/**
 * 弹幕统一视觉样式配置（预览、ASS 导出与 Skia 硬压制共用同一套比例公式与渲染参数）。
 */
data class DanmakuStyleConfig(
    val fontScale: Float = DEFAULT_FONT_SCALE,
    val opacity: Float = DEFAULT_OPACITY,
    val areaRatio: Float = DEFAULT_AREA_RATIO,
    val speedFactor: Float = DEFAULT_SPEED_FACTOR,
    val showNormal: Boolean = true,
    val showSuperChat: Boolean = true,
    /** 醒目留言（SC）卡片左边缘相对视频宽度的归一化比例（`0f..1f`，`null` 表示默认左下角）。 */
    val superChatPosX: Float? = null,
    /** 醒目留言（SC）卡片栈锚边相对视频高度的归一化比例（`0f..1f`，`null` 表示默认左下角；`< 0.5f` 自动向下堆叠，`>= 0.5f` 自动向上堆叠）。 */
    val superChatPosY: Float? = null,
    /** 弹幕时间偏移补偿（毫秒）：负数表示弹幕提前，正数表示弹幕延后。 */
    val offsetMillis: Long = DEFAULT_OFFSET_MILLIS,
    val displayMode: DanmakuDisplayMode = DanmakuDisplayMode.SCROLLING,
    /** 右侧聊天流占视频内容宽度的比例。 */
    val chatWidthRatio: Float = DEFAULT_CHAT_WIDTH_RATIO,
    /** 右侧聊天流是否展示发送者彩色昵称（匿名/折叠条自动隐藏）。 */
    val chatShowUser: Boolean = true,
    /** 右侧聊天流顶部边缘是否平滑渐隐消失。 */
    val chatFadeTop: Boolean = true,
    /** 聊天流左边缘相对视频内容宽度的归一化比例（`0f..1f`，`null` 表示默认贴右下角）。 */
    val chatPosX: Float? = null,
    /** 聊天流顶边缘相对视频内容高度的归一化比例（`0f..1f`，`null` 表示默认贴右下角）。 */
    val chatPosY: Float? = null,
    /** 右侧聊天流外观风格（磨砂气泡 / 统一面板 / 无框极简）。 */
    val chatStyle: DanmakuChatStyle = DEFAULT_CHAT_STYLE,
    /** 右侧聊天流排版模式（双行舒适 / 同行紧凑）。 */
    val chatLayout: DanmakuChatLayoutMode = DEFAULT_CHAT_LAYOUT,
    /** 气泡或统一面板的背景不透明度（`0.0f..0.85f`）。 */
    val chatBgOpacity: Float = DEFAULT_CHAT_BG_OPACITY,
    /** 气泡或统一面板的基准圆角大小（`0f..20f`，按画幅自适应缩放）。 */
    val chatCornerRadius: Float = DEFAULT_CHAT_CORNER_RADIUS,
    /** 是否展示发送者圆形头像（真实头像优先，缺失时自动显示彩色首字头像）。 */
    val chatShowAvatar: Boolean = true,
    /** 是否展示粉丝勋章微胶囊。 */
    val chatShowMedal: Boolean = true,
    /** 是否在聊天流内联展示礼物与大航海卡片。 */
    val chatShowGifts: Boolean = true,
    /** 消息条间距倍率（`0.4f..1.6f`，紧凑 / 标准 / 宽松）。 */
    val chatLineSpacing: Float = DEFAULT_CHAT_LINE_SPACING,
    /** 单条消息正文最多折行数（`1..5`）。 */
    val chatMaxLines: Int = DEFAULT_CHAT_MAX_LINES,
    /** 聊天流窗口同屏最多显示条数（`8..48`）。 */
    val chatMaxItems: Int = DEFAULT_CHAT_MAX_ITEMS,
    /** 新消息是否启用出场动效（兼容旧版布尔开关，与 [chatEnterAnimStyle] 保持同步）。 */
    val chatEnterAnim: Boolean = true,
    /** 新消息出场动效风格（关闭 / 上推淡入 / 右侧滑入 / 柔和淡入 / 轻弹缩放 / 弹性上浮）。 */
    val chatEnterAnimStyle: DanmakuChatEnterAnim =
        if (chatEnterAnim) DEFAULT_CHAT_ENTER_ANIM_STYLE else DanmakuChatEnterAnim.NONE,
    /** 醒目留言（SC）独立缩放倍率（`0.5f..2.0f`，`null` 表示跟随普通弹幕 `fontScale`）。 */
    val superChatScale: Float? = null,
) {
    val hasCustomChatPosition: Boolean
        get() = chatPosX != null || chatPosY != null

    val hasCustomSuperChatPosition: Boolean
        get() = superChatPosX != null || superChatPosY != null

    val hasCustomSuperChatScale: Boolean
        get() = superChatScale != null

    val hasCustomSuperChatLayout: Boolean
        get() = hasCustomSuperChatPosition || hasCustomSuperChatScale

    val effectiveSuperChatScale: Float
        get() = superChatScale?.takeIf { it.isFinite() }?.coerceIn(MIN_SC_SCALE, MAX_SC_SCALE)
            ?: fontScale.takeIf { it.isFinite() }?.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE)
            ?: DEFAULT_FONT_SCALE

    val effectiveChatEnterAnim: DanmakuChatEnterAnim
        get() = if (!chatEnterAnim) DanmakuChatEnterAnim.NONE else chatEnterAnimStyle

    fun withChatEnterAnim(anim: DanmakuChatEnterAnim): DanmakuStyleConfig = copy(
        chatEnterAnim = anim != DanmakuChatEnterAnim.NONE,
        chatEnterAnimStyle = anim,
    )

    fun resetChatLayout(): DanmakuStyleConfig = copy(
        chatPosX = null,
        chatPosY = null,
        chatWidthRatio = DEFAULT_CHAT_WIDTH_RATIO,
        areaRatio = DEFAULT_AREA_RATIO,
    )

    fun resetSuperChatPosition(): DanmakuStyleConfig = copy(
        superChatPosX = null,
        superChatPosY = null,
    )

    fun resetSuperChatLayout(): DanmakuStyleConfig = copy(
        superChatPosX = null,
        superChatPosY = null,
        superChatScale = null,
    )

    fun withSuperChatCorner(corner: SuperChatCornerPreset): DanmakuStyleConfig = when (corner) {
        SuperChatCornerPreset.BOTTOM_LEFT -> copy(superChatPosX = 0f, superChatPosY = 1f)
        SuperChatCornerPreset.TOP_LEFT -> copy(superChatPosX = 0f, superChatPosY = 0f)
        SuperChatCornerPreset.TOP_RIGHT -> copy(superChatPosX = RIGHT_PINNED_SC_POS_X, superChatPosY = 0f)
        SuperChatCornerPreset.BOTTOM_RIGHT -> copy(superChatPosX = RIGHT_PINNED_SC_POS_X, superChatPosY = 1f)
    }

    fun matchedSuperChatCorner(): SuperChatCornerPreset? {
        val x = superChatPosX ?: return null
        val y = superChatPosY ?: return null
        return when {
            x <= 0.02f && y >= 0.98f -> SuperChatCornerPreset.BOTTOM_LEFT
            x <= 0.02f && y <= 0.02f -> SuperChatCornerPreset.TOP_LEFT
            x >= 0.98f && y <= 0.02f -> SuperChatCornerPreset.TOP_RIGHT
            x >= 0.98f && y >= 0.98f -> SuperChatCornerPreset.BOTTOM_RIGHT
            else -> null
        }
    }

    fun sanitized(): DanmakuStyleConfig {
        val resolvedAnim = effectiveChatEnterAnim
        return copy(
            fontScale = fontScale.takeIf { it.isFinite() }?.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE) ?: DEFAULT_FONT_SCALE,
            opacity = opacity.takeIf { it.isFinite() }?.coerceIn(MIN_OPACITY, MAX_OPACITY) ?: DEFAULT_OPACITY,
            areaRatio = areaRatio.takeIf { it.isFinite() }?.coerceIn(MIN_AREA_RATIO, MAX_AREA_RATIO) ?: DEFAULT_AREA_RATIO,
            speedFactor = speedFactor.takeIf { it.isFinite() }?.coerceIn(MIN_SPEED_FACTOR, MAX_SPEED_FACTOR) ?: DEFAULT_SPEED_FACTOR,
            superChatPosX = superChatPosX?.takeIf { it.isFinite() }?.coerceIn(0f, 1f),
            superChatPosY = superChatPosY?.takeIf { it.isFinite() }?.coerceIn(0f, 1f),
            superChatScale = superChatScale?.takeIf { it.isFinite() }?.coerceIn(MIN_SC_SCALE, MAX_SC_SCALE),
            offsetMillis = offsetMillis.coerceIn(MIN_OFFSET_MILLIS, MAX_OFFSET_MILLIS),
            chatWidthRatio = chatWidthRatio.takeIf { it.isFinite() }
                ?.coerceIn(MIN_CHAT_WIDTH_RATIO, MAX_CHAT_WIDTH_RATIO)
                ?: DEFAULT_CHAT_WIDTH_RATIO,
            chatPosX = chatPosX?.takeIf { it.isFinite() }?.coerceIn(0f, 1f),
            chatPosY = chatPosY?.takeIf { it.isFinite() }?.coerceIn(0f, 1f),
            chatBgOpacity = chatBgOpacity.takeIf { it.isFinite() }
                ?.coerceIn(MIN_CHAT_BG_OPACITY, MAX_CHAT_BG_OPACITY)
                ?: DEFAULT_CHAT_BG_OPACITY,
            chatCornerRadius = chatCornerRadius.takeIf { it.isFinite() }
                ?.coerceIn(MIN_CHAT_CORNER_RADIUS, MAX_CHAT_CORNER_RADIUS)
                ?: DEFAULT_CHAT_CORNER_RADIUS,
            chatLineSpacing = chatLineSpacing.takeIf { it.isFinite() }
                ?.coerceIn(MIN_CHAT_LINE_SPACING, MAX_CHAT_LINE_SPACING)
                ?: DEFAULT_CHAT_LINE_SPACING,
            chatMaxLines = chatMaxLines.coerceIn(MIN_CHAT_MAX_LINES, MAX_CHAT_MAX_LINES),
            chatMaxItems = chatMaxItems.coerceIn(MIN_CHAT_MAX_ITEMS, MAX_CHAT_MAX_ITEMS),
            chatEnterAnim = resolvedAnim != DanmakuChatEnterAnim.NONE,
            chatEnterAnimStyle = resolvedAnim,
        )
    }

    companion object {
        const val MIN_FONT_SCALE = 0.6f
        const val MAX_FONT_SCALE = 1.8f
        const val DEFAULT_FONT_SCALE = 1.0f

        const val DEFAULT_SC_POS_X = 0.025f
        const val RIGHT_PINNED_SC_POS_X = 1.0f
        const val DEFAULT_SC_TOP_POS_Y = 0.04f
        const val DEFAULT_SC_BOTTOM_POS_Y = 0.96f

        const val MIN_SC_SCALE = 0.5f
        const val MAX_SC_SCALE = 2.0f
        const val DEFAULT_SC_SCALE = 1.0f

        const val MIN_OPACITY = 0.2f
        const val MAX_OPACITY = 1.0f
        const val DEFAULT_OPACITY = 0.85f

        const val MIN_AREA_RATIO = 0.25f
        const val MAX_AREA_RATIO = 1.0f
        const val DEFAULT_AREA_RATIO = 0.8f

        const val MIN_SPEED_FACTOR = 0.6f
        const val MAX_SPEED_FACTOR = 1.6f
        const val DEFAULT_SPEED_FACTOR = 1.0f

        const val MIN_OFFSET_MILLIS = -60_000L
        const val MAX_OFFSET_MILLIS = 60_000L
        const val DEFAULT_OFFSET_MILLIS = 0L

        const val MIN_CHAT_WIDTH_RATIO = 0.16f
        const val MAX_CHAT_WIDTH_RATIO = 0.55f
        const val DEFAULT_CHAT_WIDTH_RATIO = 0.24f

        val DEFAULT_CHAT_STYLE = DanmakuChatStyle.BUBBLE
        val DEFAULT_CHAT_LAYOUT = DanmakuChatLayoutMode.STACKED
        val DEFAULT_CHAT_ENTER_ANIM_STYLE = DanmakuChatEnterAnim.SLIDE_UP

        const val MIN_CHAT_BG_OPACITY = 0.0f
        const val MAX_CHAT_BG_OPACITY = 0.85f
        const val DEFAULT_CHAT_BG_OPACITY = 0.48f

        const val MIN_CHAT_CORNER_RADIUS = 0f
        const val MAX_CHAT_CORNER_RADIUS = 20f
        const val DEFAULT_CHAT_CORNER_RADIUS = 10f

        const val MIN_CHAT_LINE_SPACING = 0.4f
        const val MAX_CHAT_LINE_SPACING = 1.6f
        const val DEFAULT_CHAT_LINE_SPACING = 1.0f

        const val MIN_CHAT_MAX_LINES = 1
        const val MAX_CHAT_MAX_LINES = 5
        const val DEFAULT_CHAT_MAX_LINES = 3

        const val MIN_CHAT_MAX_ITEMS = 8
        const val MAX_CHAT_MAX_ITEMS = 48
        const val DEFAULT_CHAT_MAX_ITEMS = 24
    }
}

/** 将弹幕时间偏移格式化为直观提示（如 `提前 2.0s` / `不偏移` / `延后 1.5s`）。 */
/**
 * 弹幕统一过滤规则配置（播放器预览、剪辑导出、ASS 生成与 Skia 硬压制共用）。
 */
data class DanmakuFilterConfig(
    val blockedKeywords: List<String> = emptyList(),
    val blockedRegexes: List<String> = emptyList(),
    val blockedUsers: List<String> = emptyList(),
    val collapseDuplicates: Boolean = true,
    val duplicateWindowMillis: Long = DEFAULT_DUPLICATE_WINDOW_MILLIS,
    val allowChat: Boolean = true,
    val allowGift: Boolean = true,
    val allowSuperChat: Boolean = true,
    val allowMember: Boolean = true,
    val allowOther: Boolean = true,
    val filterEmoteOnly: Boolean = false,
    val filterSymbolOnly: Boolean = false,
    val minTextLength: Int = 0,
    val maxTextLength: Int = 0,
    val maxPerSecond: Int = 0,
) {
    fun sanitized(): DanmakuFilterConfig {
        val cleanMin = minTextLength.coerceIn(0, MAX_TEXT_LENGTH_LIMIT)
        val rawMax = maxTextLength.coerceIn(0, MAX_TEXT_LENGTH_LIMIT)
        val cleanMax = if (rawMax in 1 until cleanMin) cleanMin else rawMax
        return copy(
            blockedKeywords = normalizeRules(blockedKeywords, MAX_RULE_COUNT, MAX_KEYWORD_LENGTH),
            blockedRegexes = normalizeRegexRules(blockedRegexes, MAX_RULE_COUNT),
            blockedUsers = normalizeRules(blockedUsers, MAX_RULE_COUNT, MAX_USER_LENGTH),
            duplicateWindowMillis = duplicateWindowMillis.coerceIn(MIN_DUPLICATE_WINDOW_MILLIS, MAX_DUPLICATE_WINDOW_MILLIS),
            minTextLength = cleanMin,
            maxTextLength = cleanMax,
            maxPerSecond = maxPerSecond.coerceIn(0, MAX_PER_SECOND_LIMIT),
        )
    }

    companion object {
        const val MIN_DUPLICATE_WINDOW_MILLIS = 500L
        const val MAX_DUPLICATE_WINDOW_MILLIS = 15_000L
        const val DEFAULT_DUPLICATE_WINDOW_MILLIS = 3_000L

        const val MAX_RULE_COUNT = 200
        const val MAX_KEYWORD_LENGTH = 128
        const val MAX_REGEX_LENGTH = 128
        const val MAX_USER_LENGTH = 128
        const val MAX_TEXT_LENGTH_LIMIT = 500
        const val MAX_PER_SECOND_LIMIT = 500

        /** 按换行或中英文逗号拆分规则列表，去空白并去重保序。 */
        fun parseRuleList(raw: String): List<String> =
            raw.split('\n', '\r', ',', '，')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()

        /** 正则列表按行拆分（保留 `{m,n}` 量词中的逗号），去空白并去重保序。 */
        fun parseRegexList(raw: String): List<String> =
            raw.split('\n', '\r')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()

        private fun normalizeRules(rules: List<String>, maxCount: Int, maxLength: Int): List<String> {
            if (rules.isEmpty()) return emptyList()
            val out = ArrayList<String>(rules.size.coerceAtMost(maxCount))
            val seen = HashSet<String>()
            for (rule in rules) {
                val trimmed = rule.trim()
                if (trimmed.isEmpty()) continue
                val clipped = if (trimmed.length > maxLength) trimmed.substring(0, maxLength) else trimmed
                if (seen.add(clipped)) {
                    out += clipped
                    if (out.size >= maxCount) break
                }
            }
            return out
        }

        // 正则不做截断（避免把长正则拦腰截成另一条误伤正则），超长正则交由 DanmakuFilter 编译阶段安全忽略
        private fun normalizeRegexRules(rules: List<String>, maxCount: Int): List<String> {
            if (rules.isEmpty()) return emptyList()
            val out = ArrayList<String>(rules.size.coerceAtMost(maxCount))
            val seen = HashSet<String>()
            for (rule in rules) {
                val trimmed = rule.trim()
                if (trimmed.isEmpty()) continue
                if (seen.add(trimmed)) {
                    out += trimmed
                    if (out.size >= maxCount) break
                }
            }
            return out
        }
    }
}

/** 支持的全局语音识别源语言列表（兼容手机端空串与桌面端 auto）。 */
val SUBTITLE_LANGUAGES: List<Pair<String, String>> = listOf(
    "auto" to "自动识别",
    "zh" to "中文",
    "en" to "英语",
    "ja" to "日语",
    "ko" to "韩语",
    "yue" to "粤语",
)

val TARGET_LANGUAGE_CHOICES: List<Pair<String, String>> = listOf(
    "zh-Hans" to "简体中文",
    "en" to "English",
    "ja" to "日本語",
    "ko" to "한국어",
    "zh-Hant" to "繁體中文",
)

fun sanitizeSubtitleLanguage(value: String): String {
    val trimmed = value.trim()
    if (trimmed.isEmpty() || trimmed.equals("auto", ignoreCase = true)) return "auto"
    return if (trimmed in SUBTITLE_LANGUAGES.map { it.first }) trimmed else "auto"
}

/**
 * 西瓜录制支持的语音识别 (ASR) 引擎。
 */
enum class AsrEngine(val id: String, val displayName: String) {
    SENSEVOICE_LOCAL("sensevoice_local", "SenseVoice 离线小模型"),
    FUNASR_CLOUD("funasr_cloud", "阿里 FunASR 在线 API"),
    SILICONFLOW_ASR("siliconflow_asr", "硅基流动 SenseVoice 云端"),
    WHISPER_API("whisper_api", "OpenAI Whisper 兼容接口"),
    VOLCENGINE_ASR("volcengine_asr", "火山引擎大模型 ASR");

    companion object {
        fun fromId(id: String): AsrEngine = entries.firstOrNull { it.id == id } ?: SENSEVOICE_LOCAL
    }
}

/** 单个翻译引擎槽位的独立配置（切换引擎时互不覆盖）。 */
data class EngineSlotConfig(
    val model: String = "",
    val baseUrl: String = "",
    val thinking: Boolean = false,
)

/** 单个云端 ASR 引擎槽位的独立配置（切换 ASR 引擎时互不覆盖）。 */
data class AsrSlotConfig(
    val model: String = "",
    val endpoint: String = "",
    val workspaceId: String = "",
    val appId: String = "",
)

/** 完整内置识别与翻译大模型配置（与移动端 `SubtitleModelConfig` 逐字段对齐）。 */
data class SubtitleModelConfig(
    val asrEngine: AsrEngine = AsrEngine.SENSEVOICE_LOCAL,
    val asrEndpoint: String = "",
    val asrModel: String = "SenseVoiceSmall",
    val enableVad: Boolean = true,
    val enableTranslation: Boolean = false,
    val translationProvider: String = "ZHIPU",
    val translationBaseUrl: String = "",
    val translationModel: String = "glm-4-flash",
    val targetLang: String = "zh-Hans",
    val glossaryPrompt: String = "",
    val asrLocalModelId: String = "sensevoice-small",
    val vadMinSilenceSec: Float = 0.35f,
    val vadMaxSpeechSec: Int = 5,
    val aiDeepThinking: Boolean = false,
    val asrWorkspaceId: String = "",
    val asrAppId: String = "",
    val engineConfigs: Map<String, EngineSlotConfig> = emptyMap(),
    val asrConfigs: Map<String, AsrSlotConfig> = emptyMap(),
) {
    fun sanitized(): SubtitleModelConfig = copy(
        asrLocalModelId = asrLocalModelId.trim().ifBlank { "sensevoice-small" },
        vadMinSilenceSec = vadMinSilenceSec.takeIf { !it.isNaN() }?.coerceIn(0.10f, 1.50f) ?: 0.35f,
        vadMaxSpeechSec = vadMaxSpeechSec.coerceIn(1, 15),
    )
}

data class CleanupPolicy(
    val enabled: Boolean = false,
    val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
    val maxAgeDays: Int = 0,
) {
    val effective: Boolean get() = enabled && (maxTotalBytes > 0 || maxAgeDays > 0)

    fun sanitized(): CleanupPolicy = copy(
        maxTotalBytes = maxTotalBytes.coerceAtLeast(0L),
        maxAgeDays = maxAgeDays.coerceIn(0, MAX_AGE_DAYS),
    )

    companion object {
        const val GB = 1024L * 1024 * 1024
        const val DEFAULT_MAX_TOTAL_BYTES = 50L * GB
        const val MAX_AGE_DAYS = 3650

        val SIZE_CHOICES = listOf(10L * GB, 20L * GB, 50L * GB, 100L * GB, 0L)
        val AGE_CHOICES = listOf(0, 3, 7, 30, 90)

        val DEFAULT = CleanupPolicy()
    }
}

data class ReplayCleanupPolicy(
    val enabled: Boolean = false,
    val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
    val maxAgeDays: Int = DEFAULT_MAX_AGE_DAYS,
    val preferKeepHighValue: Boolean = true,
) {
    val effective: Boolean get() = enabled && (maxTotalBytes > 0L || maxAgeDays > 0)

    fun sanitized(): ReplayCleanupPolicy = copy(
        maxTotalBytes = maxTotalBytes.coerceAtLeast(0L),
        maxAgeDays = maxAgeDays.coerceIn(0, MAX_AGE_DAYS),
    )

    companion object {
        const val GB = CleanupPolicy.GB
        const val DEFAULT_MAX_TOTAL_BYTES = 15L * GB
        const val DEFAULT_MAX_AGE_DAYS = 14
        const val MAX_AGE_DAYS = CleanupPolicy.MAX_AGE_DAYS

        val MAX_BYTES_CHOICES = listOf(5L * GB, 10L * GB, 15L * GB, 30L * GB, 50L * GB, 0L)
        val MAX_AGE_DAYS_CHOICES = listOf(0, 3, 7, 14, 30, 90)

        val DEFAULT = ReplayCleanupPolicy()
    }
}

/**
 * 剪辑工作台桌面本机布局记忆（不随跨端配置导入导出同步）：
 * - leftCollapsed / inspectorCollapsed：左右边栏（素材/剪口播、属性检视）是否折叠。
 * - stageFraction：上下工作台高度占比。
 * - materialWeight / previewWeight / inspectorWeight：三栏宽度比例基准。
 */
data class ClipEditorLayoutPrefs(
    val leftCollapsed: Boolean = false,
    val inspectorCollapsed: Boolean = false,
    val stageFraction: Float = DEFAULT_STAGE_FRACTION,
    val materialWeight: Float = DEFAULT_MATERIAL_WEIGHT,
    val previewWeight: Float = DEFAULT_PREVIEW_WEIGHT,
    val inspectorWeight: Float = DEFAULT_INSPECTOR_WEIGHT,
    val popoutAlwaysOnTop: Boolean = false,
    val popoutWidthDp: Int = DEFAULT_POPOUT_WIDTH_DP,
    val popoutHeightDp: Int = DEFAULT_POPOUT_HEIGHT_DP,
    val popoutX: Int? = null,
    val popoutY: Int? = null,
) {
    fun sanitized(): ClipEditorLayoutPrefs {
        val safeFraction = if (stageFraction.isFinite()) {
            stageFraction.coerceIn(MIN_STAGE_FRACTION, MAX_STAGE_FRACTION)
        } else {
            DEFAULT_STAGE_FRACTION
        }
        val mins = doubleArrayOf(MIN_MATERIAL_WEIGHT.toDouble(), MIN_PREVIEW_WEIGHT.toDouble(), MIN_INSPECTOR_WEIGHT.toDouble())
        val maxs = doubleArrayOf(MAX_MATERIAL_WEIGHT.toDouble(), MAX_PREVIEW_WEIGHT.toDouble(), MAX_INSPECTOR_WEIGHT.toDouble())
        val vals = doubleArrayOf(
            if (materialWeight.isFinite()) materialWeight.toDouble().coerceIn(mins[0], maxs[0]) else DEFAULT_MATERIAL_WEIGHT.toDouble(),
            if (previewWeight.isFinite()) previewWeight.toDouble().coerceIn(mins[1], maxs[1]) else DEFAULT_PREVIEW_WEIGHT.toDouble(),
            if (inspectorWeight.isFinite()) inspectorWeight.toDouble().coerceIn(mins[2], maxs[2]) else DEFAULT_INSPECTOR_WEIGHT.toDouble(),
        )
        val initialSum = vals[0] + vals[1] + vals[2]
        if (initialSum <= 0.001) {
            vals[0] = DEFAULT_MATERIAL_WEIGHT.toDouble()
            vals[1] = DEFAULT_PREVIEW_WEIGHT.toDouble()
            vals[2] = DEFAULT_INSPECTOR_WEIGHT.toDouble()
        } else if (kotlin.math.abs(initialSum - 1.0) > 1e-4) {
            val pinned = BooleanArray(3)
            repeat(3) {
                var fixedSum = 0.0
                var freeSum = 0.0
                for (idx in 0..2) {
                    if (pinned[idx]) fixedSum += vals[idx] else freeSum += vals[idx]
                }
                val targetFree = (1.0 - fixedSum).coerceAtLeast(0.0)
                if (freeSum <= 1e-6) {
                    val freeCount = pinned.count { !it }.coerceAtLeast(1)
                    for (idx in 0..2) if (!pinned[idx]) vals[idx] = targetFree / freeCount
                } else {
                    val scale = targetFree / freeSum
                    for (idx in 0..2) if (!pinned[idx]) vals[idx] *= scale
                }
                var clampedAny = false
                for (idx in 0..2) {
                    if (!pinned[idx]) {
                        if (vals[idx] <= mins[idx]) {
                            vals[idx] = mins[idx]
                            pinned[idx] = true
                            clampedAny = true
                        } else if (vals[idx] >= maxs[idx]) {
                            vals[idx] = maxs[idx]
                            pinned[idx] = true
                            clampedAny = true
                        }
                    }
                }
                if (!clampedAny) return@repeat
            }
        }
        return copy(
            stageFraction = safeFraction,
            materialWeight = vals[0].toFloat(),
            previewWeight = vals[1].toFloat(),
            inspectorWeight = vals[2].toFloat(),
            popoutWidthDp = popoutWidthDp.coerceIn(MIN_POPOUT_WIDTH_DP, MAX_POPOUT_WIDTH_DP),
            popoutHeightDp = popoutHeightDp.coerceIn(MIN_POPOUT_HEIGHT_DP, MAX_POPOUT_HEIGHT_DP),
        )
    }

    companion object {
        const val MIN_STAGE_FRACTION = 0.28f
        const val MAX_STAGE_FRACTION = 0.78f
        const val DEFAULT_STAGE_FRACTION = 0.60f
        const val MIN_MATERIAL_WEIGHT = 0.14f
        const val MAX_MATERIAL_WEIGHT = 0.58f
        const val DEFAULT_MATERIAL_WEIGHT = 0.36f
        const val MIN_PREVIEW_WEIGHT = 0.24f
        const val MAX_PREVIEW_WEIGHT = 0.76f
        const val DEFAULT_PREVIEW_WEIGHT = 0.42f
        const val MIN_INSPECTOR_WEIGHT = 0.16f
        const val MAX_INSPECTOR_WEIGHT = 0.52f
        const val DEFAULT_INSPECTOR_WEIGHT = 0.22f
        const val MIN_POPOUT_WIDTH_DP = 980
        const val MAX_POPOUT_WIDTH_DP = 3840
        const val DEFAULT_POPOUT_WIDTH_DP = 1320
        const val MIN_POPOUT_HEIGHT_DP = 640
        const val MAX_POPOUT_HEIGHT_DP = 2160
        const val DEFAULT_POPOUT_HEIGHT_DP = 820
    }
}

enum class BilibiliUploadVersionMode(val id: String) {
    CLEAN_ONLY("clean_only"),
    DANMAKU_ONLY("danmaku_only"),
    DUAL_DANMAKU_FIRST("dual_danmaku_first"),
    DUAL_CLEAN_FIRST("dual_clean_first");

    val needsClean: Boolean get() = this != DANMAKU_ONLY
    val needsDanmaku: Boolean get() = this != CLEAN_ONLY
    val isDual: Boolean get() = this == DUAL_DANMAKU_FIRST || this == DUAL_CLEAN_FIRST

    companion object {
        fun fromId(id: String?): BilibiliUploadVersionMode =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: CLEAN_ONLY
    }
}

enum class BilibiliDualPublishMode(val id: String) {
    MULTI_PART("multi_part"),
    SEPARATE_ARCHIVES("separate_archives");

    companion object {
        fun fromId(id: String?): BilibiliDualPublishMode =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: MULTI_PART
    }
}

data class BilibiliUploadConfig(
    val autoUploadEnabled: Boolean = false,
    val copyright: Int = 2,
    val sourceTemplate: String = "{平台}直播间 {房间号}",
    val tid: Int = 171,
    val titleTemplate: String = "【{主播名}】{日期} {标题}",
    val tags: String = "直播录像,录播",
    val descTemplate: String = "{主播名} {日期} {时间} 直播录像",
    val line: String = "auto",
    val minDurationSeconds: Int = 60,
    val uploadCover: Boolean = true,
    val versionMode: BilibiliUploadVersionMode = BilibiliUploadVersionMode.CLEAN_ONLY,
    val dualPublishMode: BilibiliDualPublishMode = BilibiliDualPublishMode.MULTI_PART,
    val fallbackToCleanOnBurnFailure: Boolean = true,
) {
    fun sanitized(): BilibiliUploadConfig = copy(
        copyright = if (copyright == 1) 1 else 2,
        sourceTemplate = sourceTemplate.trim().take(200).ifEmpty { DEFAULT_SOURCE_TEMPLATE },
        tid = tid.coerceIn(1, 99_999),
        titleTemplate = titleTemplate.trim().take(100).ifEmpty { DEFAULT_TITLE_TEMPLATE },
        tags = tags.trim().take(200).ifEmpty { DEFAULT_TAGS },
        descTemplate = descTemplate.trim().take(1000),
        line = line.trim().lowercase().takeIf { it in SUPPORTED_LINES } ?: "auto",
        minDurationSeconds = minDurationSeconds.coerceIn(0, 7_200),
    )

    companion object {
        const val DEFAULT_SOURCE_TEMPLATE = "{平台}直播间 {房间号}"
        const val DEFAULT_TITLE_TEMPLATE = "【{主播名}】{日期} {标题}"
        const val DEFAULT_TAGS = "直播录像,录播"
        const val DEFAULT_DESC_TEMPLATE = "{主播名} {日期} {时间} 直播录像"
        val SUPPORTED_LINES = setOf("auto", "bda2", "ws", "qn", "tx", "txa")
    }
}

/**
 * 多画面监控室布局预设（上限 9 路）。
 */
enum class MultiViewLayout(val id: String, val slotCount: Int, val hasHeroSlot: Boolean = false) {
    SINGLE("single", 1, hasHeroSlot = true),
    DUAL("dual", 2, hasHeroSlot = false),
    ONE_PLUS_TWO("one_plus_two", 3, hasHeroSlot = true),
    GRID_2X2("grid_2x2", 4, hasHeroSlot = false),
    ONE_PLUS_FIVE("one_plus_five", 6, hasHeroSlot = true),
    GRID_3X3("grid_3x3", 9, hasHeroSlot = false),
    STRIP_1X3("strip_1x3", 3, hasHeroSlot = false),
    STRIP_1X4("strip_1x4", 4, hasHeroSlot = false),
    FREEFORM("freeform", 9, hasHeroSlot = false);

    /** 仅 1+2 / 1+5 这类带副屏的主画面布局支持「导播切台」；单画面（1 格）与自由窗口无固定主副格。 */
    val supportsDirectorCut: Boolean
        get() = hasHeroSlot && slotCount > 1

    companion object {
        fun fromId(id: String?): MultiViewLayout =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: GRID_2X2
    }
}

/**
 * 自由窗口布局中单个子窗口的归一化画布矩形（0f..1f），适配任意窗口缩放并可持久化。
 */
data class MultiViewWindowRect(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val zIndex: Int = 0,
) {
    fun sanitized(): MultiViewWindowRect {
        val w = (if (width.isFinite()) width else 0.46f).coerceIn(MIN_SIZE, 1f)
        val h = (if (height.isFinite()) height else 0.46f).coerceIn(MIN_SIZE, 1f)
        val cx = (if (x.isFinite()) x else 0f).coerceIn(0f, (1f - w).coerceAtLeast(0f))
        val cy = (if (y.isFinite()) y else 0f).coerceIn(0f, (1f - h).coerceAtLeast(0f))
        return copy(x = cx, y = cy, width = w, height = h, zIndex = zIndex.coerceIn(0, 10_000))
    }

    companion object {
        const val MIN_SIZE = 0.16f
    }
}

/**
 * 监控室性能/画质减负档位。
 */
enum class MultiViewQualityPreset(val id: String) {
    ECO("eco"),
    BALANCED("balanced"),
    HIGH("high");

    companion object {
        fun fromId(id: String?): MultiViewQualityPreset =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: BALANCED
    }
}

/**
 * 监控室画幅缩放模式：
 * - FIT：完整显示画面原比例（不裁切）；
 * - COVER：铺满整个监控格（消除竖屏直播黑边）。
 */
enum class MultiViewScaleMode(val id: String) {
    FIT("fit"),
    COVER("cover");

    companion object {
        fun fromId(id: String?): MultiViewScaleMode =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: FIT
    }
}

/**
 * 单格画面增强参数（Compose/Skia 渲染层实现，libmpv 与 FFmpeg 双引擎一致生效）。
 */
data class MultiViewTileVisualTransform(
    val rotationDegrees: Int = 0,
    val mirrored: Boolean = false,
    val zoom: Float = 1f,
    val nightDimmed: Boolean = false,
) {
    val isDefault: Boolean
        get() = rotationDegrees == 0 && !mirrored && zoom <= 1.001f && !nightDimmed

    fun sanitized(): MultiViewTileVisualTransform {
        val normRot = ((rotationDegrees % 360) + 360) % 360
        val cleanRot = when (normRot) {
            90, 180, 270 -> normRot
            else -> 0
        }
        val cleanZoom = (if (zoom.isFinite()) zoom else 1f).coerceIn(1f, 3f)
        return copy(rotationDegrees = cleanRot, zoom = cleanZoom)
    }
}

/**
 * 监控室命名场景预设（一键切换多套布局与上墙主播）。
 */
data class MultiViewScenePreset(
    val id: String,
    val name: String,
    val layout: MultiViewLayout = MultiViewLayout.GRID_2X2,
    val slotStreamerIds: List<String> = emptyList(),
    val scaleMode: MultiViewScaleMode = MultiViewScaleMode.FIT,
    val tileScaleOverrides: Map<String, MultiViewScaleMode> = emptyMap(),
    val tileQualityPresetOverrides: Map<String, MultiViewQualityPreset> = emptyMap(),
    val danmakuStreamerIds: Set<String> = emptySet(),
) {
    fun sanitized(): MultiViewScenePreset {
        val seen = HashSet<String>()
        val cleanSlots = slotStreamerIds.take(MultiViewPrefs.MAX_SLOTS).map { raw ->
            val t = raw.trim()
            if (t.isEmpty() || !seen.add(t)) "" else t
        }.dropLastWhile { it.isEmpty() }
        val cleanScales = LinkedHashMap<String, MultiViewScaleMode>()
        tileScaleOverrides.entries.take(MultiViewPrefs.MAX_SLOTS).forEach { (k, v) ->
            val key = k.trim()
            if (key.isNotEmpty()) cleanScales[key] = v
        }
        val cleanQuality = LinkedHashMap<String, MultiViewQualityPreset>()
        tileQualityPresetOverrides.entries.take(MultiViewPrefs.MAX_SLOTS).forEach { (k, v) ->
            val key = k.trim()
            if (key.isNotEmpty()) cleanQuality[key] = v
        }
        val cleanDm = danmakuStreamerIds.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.take(MultiViewPrefs.MAX_SLOTS).toSet()
        return copy(
            id = id.trim().ifEmpty { java.util.UUID.randomUUID().toString() },
            name = name.trim().take(32).ifEmpty { "场景" },
            slotStreamerIds = cleanSlots,
            tileScaleOverrides = cleanScales,
            tileQualityPresetOverrides = cleanQuality,
            danmakuStreamerIds = cleanDm,
        )
    }
}

/**
 * 桌面端多画面监控室本机偏好（不随跨端配置导入导出传播）。
 */
data class MultiViewPrefs(
    val prefsVersion: Int = CURRENT_PREFS_VERSION,
    val layout: MultiViewLayout = MultiViewLayout.GRID_2X2,
    val slotStreamerIds: List<String> = emptyList(),
    val qualityPreset: MultiViewQualityPreset = MultiViewQualityPreset.BALANCED,
    val tileQualityPresetOverrides: Map<String, MultiViewQualityPreset> = emptyMap(),
    val tileStreamQualityOverrides: Map<String, Int> = emptyMap(),
    val scaleMode: MultiViewScaleMode = MultiViewScaleMode.FIT,
    val tileScaleOverrides: Map<String, MultiViewScaleMode> = emptyMap(),
    val tileVisualTransforms: Map<String, MultiViewTileVisualTransform> = emptyMap(),
    val danmakuStreamerIds: Set<String> = emptySet(),
    val danmakuDisplayModeOverride: DanmakuDisplayMode? = null,
    val tileDanmakuModeOverrides: Map<String, DanmakuDisplayMode> = emptyMap(),
    val danmakuStyleOverride: DanmakuStyleConfig? = null,
    val danmakuFilterOverride: DanmakuFilterConfig? = null,
    val alertKeywords: List<String> = emptyList(),
    val gridSplitRatios: Map<String, Float> = emptyMap(),
    val freeformRects: Map<Int, MultiViewWindowRect> = emptyMap(),
    val autoFillLive: Boolean = false,
    val autoReplaceOffline: Boolean = false,
    val directorCutMode: Boolean = true,
    val autoFocusOnSurge: Boolean = false,
    val autoPeakMarkOnSurge: Boolean = false,
    val autoCatchUpLatency: Boolean = false,
    val showStreamHealthHud: Boolean = false,
    val audioNormalizeEnabled: Boolean = false,
    val multiListenDuckingEnabled: Boolean = false,
    val multiListenDuckRatio: Float = 0.25f,
    val soloMode: Boolean = true,
    val muted: Boolean = false,
    val tileVolumes: Map<String, Float> = emptyMap(),
    val scenes: List<MultiViewScenePreset> = emptyList(),
    val popoutAlwaysOnTop: Boolean = false,
    val popoutWidthDp: Int = 1200,
    val popoutHeightDp: Int = 740,
    val popoutX: Int? = null,
    val popoutY: Int? = null,
    val pipWidthDp: Int = 440,
    val pipHeightDp: Int = 260,
    val pipX: Int? = null,
    val pipY: Int? = null,
    val pipOpacity: Float = 0.94f,
    val hotkeysEnabled: Boolean = false,
    val hotkeyMute: String = DEFAULT_HOTKEY_MUTE,
    val hotkeyNextAudio: String = DEFAULT_HOTKEY_NEXT_AUDIO,
    val hotkeyMarker: String = DEFAULT_HOTKEY_MARKER,
    val hotkeySnapshot: String = DEFAULT_HOTKEY_SNAPSHOT,
    val hotkeyClickThrough: String = DEFAULT_HOTKEY_CLICK_THROUGH,
) {
    fun sanitized(): MultiViewPrefs {
        val seen = HashSet<String>()
        val cleanSlots = slotStreamerIds.take(MAX_SLOTS).map { raw ->
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || !seen.add(trimmed)) "" else trimmed
        }.dropLastWhile { it.isEmpty() }
        val cleanVolumes = LinkedHashMap<String, Float>()
        tileVolumes.entries.take(64).forEach { (k, v) ->
            val key = k.trim()
            if (key.isNotEmpty() && v.isFinite()) {
                cleanVolumes[key] = v.coerceIn(0f, 1f)
            }
        }
        val cleanScales = LinkedHashMap<String, MultiViewScaleMode>()
        tileScaleOverrides.entries.take(64).forEach { (k, v) ->
            val key = k.trim()
            if (key.isNotEmpty()) cleanScales[key] = v
        }
        val cleanVisuals = LinkedHashMap<String, MultiViewTileVisualTransform>()
        tileVisualTransforms.entries.take(64).forEach { (k, v) ->
            val key = k.trim()
            val cleaned = v.sanitized()
            if (key.isNotEmpty() && !cleaned.isDefault) cleanVisuals[key] = cleaned
        }
        val cleanQualityPresets = LinkedHashMap<String, MultiViewQualityPreset>()
        tileQualityPresetOverrides.entries.take(64).forEach { (k, v) ->
            val key = k.trim()
            if (key.isNotEmpty()) cleanQualityPresets[key] = v
        }
        val cleanStreamQualities = LinkedHashMap<String, Int>()
        tileStreamQualityOverrides.entries.take(64).forEach { (k, v) ->
            val key = k.trim()
            if (key.isNotEmpty() && v > 0 && v != com.liverec.desktop.platform.QUALITY_AUTO) cleanStreamQualities[key] = v
        }
        val cleanDanmakuIds = LinkedHashSet<String>()
        danmakuStreamerIds.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(64)
            .forEach { cleanDanmakuIds.add(it) }
        val cleanDanmakuModes = LinkedHashMap<String, DanmakuDisplayMode>()
        tileDanmakuModeOverrides.entries.take(64).forEach { (k, v) ->
            val key = k.trim()
            if (key.isNotEmpty()) cleanDanmakuModes[key] = v
        }
        val cleanSplitRatios = LinkedHashMap<String, Float>()
        gridSplitRatios.entries.take(16).forEach { (k, v) ->
            val key = k.trim()
            if (key.isNotEmpty() && v.isFinite()) {
                cleanSplitRatios[key] = v.coerceIn(0.22f, 0.78f)
            }
        }
        val cleanFreeform = LinkedHashMap<Int, MultiViewWindowRect>()
        freeformRects.forEach { (slot, rect) ->
            if (slot in 0 until MAX_SLOTS) {
                cleanFreeform[slot] = rect.sanitized()
            }
        }
        val cleanKeywords = alertKeywords.asSequence()
            .map { it.trim().take(24) }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .take(24)
            .toList()
        val cleanDuckRatio = (if (multiListenDuckRatio.isFinite()) multiListenDuckRatio else 0.25f).coerceIn(0.10f, 0.70f)
        val cleanPipOpacity = (if (pipOpacity.isFinite()) pipOpacity else 0.94f).coerceIn(0.25f, 1f)
        val cleanScenes = scenes
            .map { it.sanitized() }
            .distinctBy { it.id }
            .take(MAX_SCENES)
        return copy(
            prefsVersion = prefsVersion.coerceAtLeast(CURRENT_PREFS_VERSION),
            slotStreamerIds = cleanSlots,
            tileQualityPresetOverrides = cleanQualityPresets,
            tileStreamQualityOverrides = cleanStreamQualities,
            tileVolumes = cleanVolumes,
            tileScaleOverrides = cleanScales,
            tileVisualTransforms = cleanVisuals,
            danmakuStreamerIds = cleanDanmakuIds,
            tileDanmakuModeOverrides = cleanDanmakuModes,
            danmakuStyleOverride = danmakuStyleOverride?.sanitized(),
            danmakuFilterOverride = danmakuFilterOverride?.sanitized(),
            alertKeywords = cleanKeywords,
            gridSplitRatios = cleanSplitRatios,
            freeformRects = cleanFreeform,
            multiListenDuckRatio = cleanDuckRatio,
            scenes = cleanScenes,
            popoutWidthDp = popoutWidthDp.coerceIn(760, 3840),
            popoutHeightDp = popoutHeightDp.coerceIn(480, 2160),
            popoutX = popoutX?.coerceIn(-10_000, 20_000),
            popoutY = popoutY?.coerceIn(-10_000, 20_000),
            pipWidthDp = pipWidthDp.coerceIn(280, 1920),
            pipHeightDp = pipHeightDp.coerceIn(160, 1080),
            pipX = pipX?.coerceIn(-10_000, 20_000),
            pipY = pipY?.coerceIn(-10_000, 20_000),
            pipOpacity = cleanPipOpacity,
            hotkeyMute = hotkeyMute.trim().take(32),
            hotkeyNextAudio = hotkeyNextAudio.trim().take(32),
            hotkeyMarker = hotkeyMarker.trim().take(32),
            hotkeySnapshot = hotkeySnapshot.trim().take(32),
            hotkeyClickThrough = hotkeyClickThrough.trim().take(32),
        )
    }

    companion object {
        const val MAX_SLOTS = 9
        const val MAX_SCENES = 16
        const val CURRENT_PREFS_VERSION = 2
        const val DEFAULT_HOTKEY_MUTE = "Ctrl+Alt+M"
        const val DEFAULT_HOTKEY_NEXT_AUDIO = "Ctrl+Alt+N"
        const val DEFAULT_HOTKEY_MARKER = "Ctrl+Alt+B"
        const val DEFAULT_HOTKEY_SNAPSHOT = "Ctrl+Alt+S"
        const val DEFAULT_HOTKEY_CLICK_THROUGH = "Ctrl+Alt+P"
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
    val sessionDirNameTemplate: String = com.liverec.desktop.core.FileNamingTemplate.DEFAULT_SESSION_DIR_TEMPLATE,
    val exportFileNameTemplate: String = com.liverec.desktop.core.FileNamingTemplate.DEFAULT_EXPORT_FILE_TEMPLATE,
    val minimizeToTrayOnClose: Boolean = true,
    val desktopNotificationOnLive: Boolean = true,
    val ffmpegPath: String = defaultFfmpegPath(),
    val hardwareAcceleration: String = "auto", // auto, nvenc, qsv, amf, none
    val customPlayerPath: String = "", // 自定义播放器路径（如 PotPlayer、VLC），为空时自动探测
    val autoLoadDanmaku: Boolean = true, // 播放时是否自动挂载 ASS 弹幕字幕
    val preventSleepWhileRecording: Boolean = true, // 录制期间阻止系统睡眠/屏幕息屏
    val themeMode: String = "dark", // 界面视觉风格：dark (黑), light (白)
    val card3dEffectsEnabled: Boolean = true, // 卡片悬浮 3D 倾角与常驻流光动效
    val uiRenderApi: String = UI_RENDER_API_AUTO, // 界面图形渲染引擎：auto, direct3d, opengl, software
    val recordingBackendMode: String = RECORDING_BACKEND_AUTO, // 录制引擎模式：auto(轻后台), in_process(进程内兼容回退)
    val appLanguage: String = DEFAULT_APP_LANGUAGE, // 界面显示语言：zh-CN 等 9 种支持语言

    val autoSubtitle: Boolean = false,
    val subtitleModuleEnabled: Boolean = true,
    val subtitleEngineMode: String = "local",
    val subtitleAsrApiUrl: String = "",
    val subtitleAsrApiKey: String = "",
    val subtitleAsrModel: String = "",
    val subtitleTranslateApiUrl: String = "",
    val subtitleTranslateApiKey: String = "",
    val subtitleTranslateModel: String = "",
    val subtitleTargetLanguage: String = "zh-Hans",
    val subtitleProjectPath: String = "",
    val subtitlePythonPath: String = "",
    val subtitleExecutablePath: String = "",
    val subtitleLanguage: String = "auto",
    val subtitleTranslate: Boolean = false,
    val subtitleAllowNetwork: Boolean = false,
    val subtitleModelMode: String = "follow",
    val subtitleAsrModelOverride: String = "",
    val subtitleTranslationBackendOverride: String = "",
    val subtitleTranslationModelOverride: String = "",
    val subtitleTranslationBaseUrlOverride: String = "",
    val subtitleSourceLanguageOverride: String = "",
    val subtitleTargetLanguageOverride: String = "",
    val subtitleDomainStyleOverride: String = "",
    val subtitleExportMode: String = "soft",
    val subtitleEnabled: Boolean = true,
    val subtitleRecognizeOnly: Boolean = false,
    val subtitleModel: SubtitleModelConfig = SubtitleModelConfig(),
    val subtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig(),

    val aiProfiles: List<AiProfile> = emptyList(),
    val activeAiProfileId: String = "",
    val visionAiProfileId: String = "",
    val aiFrameCount: Int = 12,

    // 弹幕录制高级偏好
    val recordDanmakuGift: Boolean = false, // 礼物录制（默认关，避免小礼物刷屏）
    val minGiftPriceRmb: Int = DEFAULT_MIN_GIFT_PRICE_RMB, // 最低礼物价值门槛（元），0 表示不过滤
    val recordDanmakuSuperChat: Boolean = true, // 醒目留言录制（默认开）
    val filterDuplicateDanmaku: Boolean = true, // 重复弹幕折叠去重
    val danmakuStyle: DanmakuStyleConfig = DanmakuStyleConfig(),
    val danmakuFilter: DanmakuFilterConfig = DanmakuFilterConfig(),

    // 即时回放：房间可覆写时长与灵敏度，按回溯时间与本机安全上限管理，热键与存储方式只在本机生效。
    val replayDurationSeconds: Int = DEFAULT_REPLAY_DURATION_SECONDS,
    val replayMaxBufferBytes: Long = DEFAULT_REPLAY_MAX_BUFFER_BYTES,
    val replayBufferStorageMode: ReplayBufferStorageMode = ReplayBufferStorageMode.DEFAULT,
    val replayHotkeyEnabled: Boolean = true,
    val replayHotkey: String = DEFAULT_REPLAY_HOTKEY,
    val replayAutoSaveOnDanmakuSurge: Boolean = true,
    val replaySurgeSensitivity: ReplaySurgeSensitivity = ReplaySurgeSensitivity.DEFAULT,
    val replaySurgeCooldownSeconds: Int = DEFAULT_REPLAY_SURGE_COOLDOWN_SECONDS,
    val replaySurgeCustomEnabled: Boolean = true,
    val replaySurgeWindowSeconds: Int = DEFAULT_REPLAY_SURGE_WINDOW_SECONDS,
    val replaySurgeMinBurstCount: Int = DEFAULT_REPLAY_SURGE_MIN_BURST_COUNT,
    val replaySurgeMinMultiplier: Double = DEFAULT_REPLAY_SURGE_MIN_MULTIPLIER,
    val replaySurgePreSeconds: Int = DEFAULT_REPLAY_SURGE_PRE_SECONDS,
    val replaySurgePostSeconds: Int = DEFAULT_REPLAY_SURGE_POST_SECONDS,
    val replaySurgeSmartExtend: Boolean = true,
    val replaySurgeMaxPostSeconds: Int = DEFAULT_REPLAY_SURGE_MAX_POST_SECONDS,
    val replaySurgeSmartScoring: Boolean = true,
    val replaySurgeBitrateLagCompensation: Boolean = true,
    val replaySurgeQuietTailSeconds: Int = DEFAULT_REPLAY_SURGE_QUIET_TAIL_SECONDS,
    val replaySurgeAutoBookmarks: Boolean = true,
    val replayManualIncrementalSave: Boolean = true,
    val replayHotkeyAction: ReplayHotkeyAction = ReplayHotkeyAction.DEFAULT,
    val replayManualForwardPreSeconds: Int = DEFAULT_REPLAY_MANUAL_FORWARD_PRE_SECONDS,
    val replayManualForwardPostSeconds: Int = DEFAULT_REPLAY_MANUAL_FORWARD_POST_SECONDS,
    val replayManualIncrementalOverlapSeconds: Int = DEFAULT_REPLAY_MANUAL_INCREMENTAL_OVERLAP_SECONDS,
    val replaySurgeBitrateLagMaxSeconds: Int = DEFAULT_REPLAY_SURGE_BITRATE_LAG_MAX_SECONDS,
    val replayCleanup: ReplayCleanupPolicy = ReplayCleanupPolicy(),
    // 媒体库一级页面房间卡片自定义排序（本机界面偏好，不随跨端配置导入导出同步）
    val libraryRoomOrder: List<String> = emptyList(),
    // 剪辑工作台左右边栏折叠状态与面板分割比例（本机界面偏好，不随跨端配置导入导出同步）
    val clipEditorLayout: ClipEditorLayoutPrefs = ClipEditorLayoutPrefs(),
    // B 站自动投稿配置（默认关闭，跨端导入不静默翻开自动上传开关）
    val bilibiliUpload: BilibiliUploadConfig = BilibiliUploadConfig(),
    // 多画面监控室本机排布与性能偏好（本机视图习惯，不随跨端配置同步）
    val multiViewPrefs: MultiViewPrefs = MultiViewPrefs(),
) {
    fun effectiveReplaySurgeParams(): ReplaySurgeParams =
        ReplaySurgeParams(
            windowSeconds = replaySurgeWindowSeconds,
            minBurstCount = replaySurgeMinBurstCount,
            minMultiplier = replaySurgeMinMultiplier,
        ).sanitized()

    fun sanitized(): MonitorConfig {
        val cleanPostSeconds = sanitizeReplaySurgePostSeconds(replaySurgePostSeconds)
        return copy(
            aiProfiles = aiProfiles.map { it.sanitized() }.distinctBy { it.id },
            uiRenderApi = sanitizeUiRenderApi(uiRenderApi),
            recordingBackendMode = sanitizeRecordingBackendMode(recordingBackendMode),
            appLanguage = sanitizeAppLanguage(appLanguage),
            sessionDirNameTemplate = com.liverec.desktop.core.FileNamingTemplate.sanitizeTemplate(
                sessionDirNameTemplate,
                com.liverec.desktop.core.FileNamingTemplate.DEFAULT_SESSION_DIR_TEMPLATE,
            ),
            exportFileNameTemplate = com.liverec.desktop.core.FileNamingTemplate.sanitizeTemplate(
                exportFileNameTemplate,
                com.liverec.desktop.core.FileNamingTemplate.DEFAULT_EXPORT_FILE_TEMPLATE,
            ),
            aiFrameCount = aiFrameCount.coerceIn(4, 24),
            minGiftPriceRmb = minGiftPriceRmb.coerceAtLeast(0),
            pollIntervalSeconds = pollIntervalSeconds.coerceIn(MIN_POLL_SECONDS, MAX_POLL_SECONDS),
            maxConcurrentRecordings = sanitizeConcurrency(maxConcurrentRecordings, MAX_CONCURRENT_LIMIT, DEFAULT_MAX_CONCURRENT_RECORDINGS),
            maxConcurrentConversions = sanitizeConcurrency(maxConcurrentConversions, MAX_CONVERSION_CONCURRENT_LIMIT, DEFAULT_MAX_CONCURRENT_CONVERSIONS),
            segmentMinutes = sanitizeSegmentMinutes(segmentMinutes),
            replayDurationSeconds = sanitizeReplayDurationSeconds(replayDurationSeconds),
            replayMaxBufferBytes = replayMaxBufferBytes.coerceAtLeast(0L),
            replayHotkey = replayHotkey.trim().ifBlank { DEFAULT_REPLAY_HOTKEY },
            replaySurgeCooldownSeconds = sanitizeReplaySurgeCooldownSeconds(replaySurgeCooldownSeconds),
            replaySurgeWindowSeconds = sanitizeReplaySurgeWindowSeconds(replaySurgeWindowSeconds),
            replaySurgeMinBurstCount = sanitizeReplaySurgeMinBurstCount(replaySurgeMinBurstCount),
            replaySurgeMinMultiplier = sanitizeReplaySurgeMinMultiplier(replaySurgeMinMultiplier),
            replaySurgePreSeconds = sanitizeReplaySurgePreSeconds(replaySurgePreSeconds),
            replaySurgePostSeconds = cleanPostSeconds,
            replaySurgeMaxPostSeconds = sanitizeReplaySurgeMaxPostSeconds(replaySurgeMaxPostSeconds, cleanPostSeconds),
            replaySurgeQuietTailSeconds = sanitizeReplaySurgeQuietTailSeconds(replaySurgeQuietTailSeconds),
            replayManualForwardPreSeconds = sanitizeReplayManualForwardPreSeconds(replayManualForwardPreSeconds),
            replayManualForwardPostSeconds = sanitizeReplayManualForwardPostSeconds(replayManualForwardPostSeconds),
            replayManualIncrementalOverlapSeconds = sanitizeReplayManualIncrementalOverlapSeconds(replayManualIncrementalOverlapSeconds),
            replaySurgeBitrateLagMaxSeconds = sanitizeReplaySurgeBitrateLagMaxSeconds(replaySurgeBitrateLagMaxSeconds),
            replayCleanup = replayCleanup.sanitized(),
            subtitleEngineMode = if (subtitleEngineMode == "cloud") "cloud" else "local",
            subtitleAsrApiUrl = subtitleAsrApiUrl.trim(),
            subtitleAsrApiKey = subtitleAsrApiKey.trim(),
            subtitleAsrModel = subtitleAsrModel.trim(),
            subtitleTranslateApiUrl = subtitleTranslateApiUrl.trim(),
            subtitleTranslateApiKey = subtitleTranslateApiKey.trim(),
            subtitleTranslateModel = subtitleTranslateModel.trim(),
            subtitleTargetLanguage = subtitleTargetLanguage.trim().ifBlank { "zh-Hans" },
            subtitleModelMode = if (subtitleModelMode == "override") "override" else "follow",
            subtitleModel = subtitleModel.sanitized(),
            subtitleStyle = subtitleStyle.sanitized(),
            danmakuStyle = danmakuStyle.sanitized(),
            danmakuFilter = danmakuFilter.sanitized(),
            cleanup = cleanup.sanitized(),
            libraryRoomOrder = libraryRoomOrder.asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .toList(),
            clipEditorLayout = clipEditorLayout.sanitized(),
            bilibiliUpload = bilibiliUpload.sanitized(),
            multiViewPrefs = multiViewPrefs.sanitized(),
        )
    }

    companion object {
        const val MIN_POLL_SECONDS = 10
        const val MAX_POLL_SECONDS = 1800
        const val DEFAULT_POLL_SECONDS = 30
        const val DEFAULT_APP_LANGUAGE = "zh-CN"
        val SUPPORTED_APP_LANGUAGES = setOf("zh-CN", "zh-TW", "en", "ja", "ko", "es", "fr", "de", "ru")

        const val UI_RENDER_API_AUTO = "auto"
        const val UI_RENDER_API_DIRECT3D = "direct3d"
        const val UI_RENDER_API_OPENGL = "opengl"
        const val UI_RENDER_API_SOFTWARE = "software"

        const val RECORDING_BACKEND_AUTO = "auto"
        const val RECORDING_BACKEND_IN_PROCESS = "in_process"

        fun sanitizeRecordingBackendMode(raw: String?): String = when (raw?.trim()?.lowercase(Locale.ROOT)) {
            RECORDING_BACKEND_IN_PROCESS -> RECORDING_BACKEND_IN_PROCESS
            else -> RECORDING_BACKEND_AUTO
        }

        fun sanitizeUiRenderApi(raw: String?): String = when (raw?.trim()?.lowercase(Locale.ROOT)) {
            UI_RENDER_API_DIRECT3D -> UI_RENDER_API_DIRECT3D
            UI_RENDER_API_OPENGL -> UI_RENDER_API_OPENGL
            UI_RENDER_API_SOFTWARE -> UI_RENDER_API_SOFTWARE
            else -> UI_RENDER_API_AUTO
        }

        fun sanitizeAppLanguage(raw: String?): String =
            SUPPORTED_APP_LANGUAGES.firstOrNull { it.equals(raw?.trim(), ignoreCase = true) }
                ?: DEFAULT_APP_LANGUAGE

        const val UNLIMITED_CONCURRENCY = 0

        const val MAX_CONCURRENT_LIMIT = 10
        const val DEFAULT_MAX_CONCURRENT_RECORDINGS = 3

        const val MAX_CONVERSION_CONCURRENT_LIMIT = 5
        const val DEFAULT_MAX_CONCURRENT_CONVERSIONS = 2
        const val DEFAULT_MIN_GIFT_PRICE_RMB = 1

        const val MIN_SEGMENT_MINUTES = 5
        const val MAX_SEGMENT_MINUTES = 240
        const val DEFAULT_SEGMENT_MINUTES = 30

        val SEGMENT_MINUTE_CHOICES = listOf(5, 10, 30, 60, 120, SEGMENT_NEVER)

        const val MIN_REPLAY_DURATION_SECONDS = 30
        const val MAX_REPLAY_DURATION_SECONDS = 1200
        const val DEFAULT_REPLAY_DURATION_SECONDS = 300

        val REPLAY_DURATION_CHOICES = listOf(30, 60, 120, 180, 300, 600, 900, 1200)

        const val DEFAULT_REPLAY_MAX_BUFFER_BYTES = 0L

        val REPLAY_BUFFER_SIZE_CHOICES = listOf(1L * CleanupPolicy.GB, 2L * CleanupPolicy.GB, 4L * CleanupPolicy.GB, 8L * CleanupPolicy.GB, 0L)

        const val DEFAULT_REPLAY_HOTKEY = "Alt+F10"

        const val MIN_REPLAY_SURGE_COOLDOWN_SECONDS = 10
        const val MAX_REPLAY_SURGE_COOLDOWN_SECONDS = 600
        const val DEFAULT_REPLAY_SURGE_COOLDOWN_SECONDS = 60

        val REPLAY_SURGE_COOLDOWN_CHOICES = listOf(30, 60, 120, 180, 300, 600)

        const val MIN_REPLAY_SURGE_WINDOW_SECONDS = ReplaySurgeParams.MIN_WINDOW_SECONDS
        const val MAX_REPLAY_SURGE_WINDOW_SECONDS = ReplaySurgeParams.MAX_WINDOW_SECONDS
        const val DEFAULT_REPLAY_SURGE_WINDOW_SECONDS = ReplaySurgeParams.DEFAULT_WINDOW_SECONDS

        const val MIN_REPLAY_SURGE_MIN_BURST_COUNT = ReplaySurgeParams.MIN_BURST_COUNT
        const val MAX_REPLAY_SURGE_MIN_BURST_COUNT = ReplaySurgeParams.MAX_BURST_COUNT
        const val DEFAULT_REPLAY_SURGE_MIN_BURST_COUNT = ReplaySurgeParams.DEFAULT_MIN_BURST_COUNT

        const val MIN_REPLAY_SURGE_MIN_MULTIPLIER = ReplaySurgeParams.MIN_MULTIPLIER
        const val MAX_REPLAY_SURGE_MIN_MULTIPLIER = ReplaySurgeParams.MAX_MULTIPLIER
        const val DEFAULT_REPLAY_SURGE_MIN_MULTIPLIER = ReplaySurgeParams.DEFAULT_MIN_MULTIPLIER

        const val REPLAY_SURGE_PRE_FOLLOW_WINDOW = 0
        const val MIN_REPLAY_SURGE_PRE_SECONDS = 5
        const val MAX_REPLAY_SURGE_PRE_SECONDS = MAX_REPLAY_DURATION_SECONDS
        const val DEFAULT_REPLAY_SURGE_PRE_SECONDS = 30
        val REPLAY_SURGE_PRE_CHOICES = listOf(15, 30, 60, 120, REPLAY_SURGE_PRE_FOLLOW_WINDOW)

        const val MIN_REPLAY_SURGE_POST_SECONDS = 0
        const val MAX_REPLAY_SURGE_POST_SECONDS = 180
        const val DEFAULT_REPLAY_SURGE_POST_SECONDS = 20
        val REPLAY_SURGE_POST_CHOICES = listOf(0, 10, 15, 20, 30, 45, 60)

        const val MIN_REPLAY_SURGE_MAX_POST_SECONDS = 10
        const val MAX_REPLAY_SURGE_MAX_POST_SECONDS = 600
        const val DEFAULT_REPLAY_SURGE_MAX_POST_SECONDS = 60
        val REPLAY_SURGE_MAX_POST_CHOICES = listOf(30, 45, 60, 90, 120, 180)

        const val MIN_REPLAY_SURGE_QUIET_TAIL_SECONDS = 3
        const val MAX_REPLAY_SURGE_QUIET_TAIL_SECONDS = 60
        const val DEFAULT_REPLAY_SURGE_QUIET_TAIL_SECONDS = 12
        val REPLAY_SURGE_QUIET_TAIL_CHOICES = listOf(6, 8, 12, 15, 20)

        const val MIN_REPLAY_MANUAL_FORWARD_PRE_SECONDS = 5
        const val MAX_REPLAY_MANUAL_FORWARD_PRE_SECONDS = MAX_REPLAY_DURATION_SECONDS
        const val DEFAULT_REPLAY_MANUAL_FORWARD_PRE_SECONDS = REPLAY_SURGE_PRE_FOLLOW_WINDOW
        val REPLAY_MANUAL_FORWARD_PRE_CHOICES = listOf(15, 30, 60, 120, REPLAY_SURGE_PRE_FOLLOW_WINDOW)

        const val MIN_REPLAY_MANUAL_FORWARD_POST_SECONDS = 5
        const val MAX_REPLAY_MANUAL_FORWARD_POST_SECONDS = 300
        const val DEFAULT_REPLAY_MANUAL_FORWARD_POST_SECONDS = DEFAULT_REPLAY_SURGE_POST_SECONDS
        val REPLAY_MANUAL_FORWARD_POST_CHOICES = listOf(10, 15, 20, 30, 45, 60, 90, 120)

        const val DEFAULT_REPLAY_MANUAL_INCREMENTAL_OVERLAP_SECONDS = 5
        const val MIN_REPLAY_MANUAL_INCREMENTAL_OVERLAP_SECONDS = 0
        const val MAX_REPLAY_MANUAL_INCREMENTAL_OVERLAP_SECONDS = 30
        val REPLAY_MANUAL_INCREMENTAL_OVERLAP_CHOICES = listOf(0, 3, 5, 10, 15, 30)

        const val DEFAULT_REPLAY_SURGE_BITRATE_LAG_MAX_SECONDS = 8
        const val MIN_REPLAY_SURGE_BITRATE_LAG_MAX_SECONDS = 2
        const val MAX_REPLAY_SURGE_BITRATE_LAG_MAX_SECONDS = 20
        val REPLAY_SURGE_BITRATE_LAG_MAX_CHOICES = listOf(4, 6, 8, 10, 12, 15, 20)

        fun defaultRecordingRoot(): String {
            val userHome = System.getProperty("user.home") ?: "C:"
            return File(userHome, "LiveRecRecordings").absolutePath
        }

        fun defaultFfmpegPath(): String =
            com.liverec.desktop.core.BundledToolPaths.resolveFfmpegPath("")
    }
}

fun sanitizeReplayDurationSeconds(seconds: Int): Int =
    seconds.coerceIn(MonitorConfig.MIN_REPLAY_DURATION_SECONDS, MonitorConfig.MAX_REPLAY_DURATION_SECONDS)

fun sanitizePerRoomReplayDurationSeconds(seconds: Int): Int =
    if (seconds == REPLAY_DURATION_INHERIT) REPLAY_DURATION_INHERIT else sanitizeReplayDurationSeconds(seconds)

fun effectiveReplayDurationSeconds(perRoom: Int, global: Int): Int =
    sanitizeReplayDurationSeconds(if (perRoom == REPLAY_DURATION_INHERIT) global else perRoom)

fun formatCompactSecondsLabel(seconds: Int): String {
    val clean = seconds.coerceAtLeast(0)
    return when {
        clean < 60 -> "$clean 秒"
        clean % 60 == 0 -> "${clean / 60} 分钟"
        else -> "${clean / 60} 分 ${clean % 60} 秒"
    }
}

fun formatReplayDurationLabel(seconds: Int, inheritLabel: String = "跟随全局默认"): String {
    if (seconds == REPLAY_DURATION_INHERIT) return inheritLabel
    return formatCompactSecondsLabel(sanitizeReplayDurationSeconds(seconds))
}

fun sanitizeReplaySurgeCooldownSeconds(seconds: Int): Int =
    seconds.coerceIn(
        MonitorConfig.MIN_REPLAY_SURGE_COOLDOWN_SECONDS,
        MonitorConfig.MAX_REPLAY_SURGE_COOLDOWN_SECONDS,
    )

fun formatReplaySurgeParamsSummary(params: ReplaySurgeParams): String {
    val clean = params.sanitized()
    return "${clean.windowSeconds} 秒 ≥ ${clean.minBurstCount} 条 · " +
        "${String.format(java.util.Locale.ROOT, "%.1f", clean.minMultiplier)} 倍"
}

fun formatReplaySurgeCooldownLabel(seconds: Int): String =
    formatCompactSecondsLabel(sanitizeReplaySurgeCooldownSeconds(seconds))

fun sanitizeReplaySurgeWindowSeconds(seconds: Int): Int =
    seconds.coerceIn(
        MonitorConfig.MIN_REPLAY_SURGE_WINDOW_SECONDS,
        MonitorConfig.MAX_REPLAY_SURGE_WINDOW_SECONDS,
    )

fun sanitizeReplaySurgeMinBurstCount(count: Int): Int =
    count.coerceIn(
        MonitorConfig.MIN_REPLAY_SURGE_MIN_BURST_COUNT,
        MonitorConfig.MAX_REPLAY_SURGE_MIN_BURST_COUNT,
    )

fun sanitizeReplaySurgeMinMultiplier(multiplier: Double): Double {
    if (!multiplier.isFinite()) return MonitorConfig.DEFAULT_REPLAY_SURGE_MIN_MULTIPLIER
    val clamped = multiplier.coerceIn(
        MonitorConfig.MIN_REPLAY_SURGE_MIN_MULTIPLIER,
        MonitorConfig.MAX_REPLAY_SURGE_MIN_MULTIPLIER,
    )
    return kotlin.math.round(clamped * 10.0) / 10.0
}

fun sanitizeReplaySurgePreSeconds(seconds: Int): Int =
    if (seconds == MonitorConfig.REPLAY_SURGE_PRE_FOLLOW_WINDOW) {
        MonitorConfig.REPLAY_SURGE_PRE_FOLLOW_WINDOW
    } else {
        seconds.coerceIn(
            MonitorConfig.MIN_REPLAY_SURGE_PRE_SECONDS,
            MonitorConfig.MAX_REPLAY_SURGE_PRE_SECONDS,
        )
    }

fun sanitizeReplaySurgePostSeconds(seconds: Int): Int =
    seconds.coerceIn(
        MonitorConfig.MIN_REPLAY_SURGE_POST_SECONDS,
        MonitorConfig.MAX_REPLAY_SURGE_POST_SECONDS,
    )

fun sanitizeReplaySurgeMaxPostSeconds(maxSeconds: Int, postSeconds: Int = 0): Int {
    val cleanPost = sanitizeReplaySurgePostSeconds(postSeconds)
    val clamped = maxSeconds.coerceIn(
        MonitorConfig.MIN_REPLAY_SURGE_MAX_POST_SECONDS,
        MonitorConfig.MAX_REPLAY_SURGE_MAX_POST_SECONDS,
    )
    return if (cleanPost > 0) clamped.coerceAtLeast(cleanPost) else clamped
}

private fun formatReplaySurgeSpanSeconds(seconds: Int): String = when {
    seconds <= 90 -> "$seconds 秒"
    seconds % 60 == 0 -> "${seconds / 60} 分钟"
    else -> "${seconds / 60} 分 ${seconds % 60} 秒"
}

fun formatReplaySurgePreLabel(seconds: Int): String {
    val clean = sanitizeReplaySurgePreSeconds(seconds)
    return if (clean == MonitorConfig.REPLAY_SURGE_PRE_FOLLOW_WINDOW) {
        "跟随回溯时长"
    } else {
        formatReplaySurgeSpanSeconds(clean)
    }
}

fun formatReplaySurgePostLabel(seconds: Int): String {
    val clean = sanitizeReplaySurgePostSeconds(seconds)
    return if (clean == 0) "不续录" else formatReplaySurgeSpanSeconds(clean)
}

fun formatReplaySurgeMaxPostLabel(seconds: Int): String {
    val clean = sanitizeReplaySurgeMaxPostSeconds(seconds)
    return formatReplaySurgeSpanSeconds(clean)
}

fun sanitizeReplaySurgeQuietTailSeconds(seconds: Int): Int =
    seconds.coerceIn(
        MonitorConfig.MIN_REPLAY_SURGE_QUIET_TAIL_SECONDS,
        MonitorConfig.MAX_REPLAY_SURGE_QUIET_TAIL_SECONDS,
    )

fun formatReplaySurgeQuietTailLabel(seconds: Int): String {
    val clean = sanitizeReplaySurgeQuietTailSeconds(seconds)
    return "$clean 秒"
}

fun sanitizeReplayManualForwardPreSeconds(seconds: Int): Int =
    if (seconds == MonitorConfig.REPLAY_SURGE_PRE_FOLLOW_WINDOW) {
        MonitorConfig.REPLAY_SURGE_PRE_FOLLOW_WINDOW
    } else {
        seconds.coerceIn(
            MonitorConfig.MIN_REPLAY_MANUAL_FORWARD_PRE_SECONDS,
            MonitorConfig.MAX_REPLAY_MANUAL_FORWARD_PRE_SECONDS,
        )
    }

fun sanitizeReplayManualForwardPostSeconds(seconds: Int): Int =
    seconds.coerceIn(
        MonitorConfig.MIN_REPLAY_MANUAL_FORWARD_POST_SECONDS,
        MonitorConfig.MAX_REPLAY_MANUAL_FORWARD_POST_SECONDS,
    )

fun sanitizeReplayManualIncrementalOverlapSeconds(seconds: Int): Int =
    seconds.coerceIn(
        MonitorConfig.MIN_REPLAY_MANUAL_INCREMENTAL_OVERLAP_SECONDS,
        MonitorConfig.MAX_REPLAY_MANUAL_INCREMENTAL_OVERLAP_SECONDS,
    )

fun sanitizeReplaySurgeBitrateLagMaxSeconds(seconds: Int): Int =
    seconds.coerceIn(
        MonitorConfig.MIN_REPLAY_SURGE_BITRATE_LAG_MAX_SECONDS,
        MonitorConfig.MAX_REPLAY_SURGE_BITRATE_LAG_MAX_SECONDS,
    )

fun formatReplayManualForwardPreLabel(seconds: Int): String {
    val clean = sanitizeReplayManualForwardPreSeconds(seconds)
    return if (clean == MonitorConfig.REPLAY_SURGE_PRE_FOLLOW_WINDOW) {
        "跟随回溯时长"
    } else {
        formatReplaySurgeSpanSeconds(clean)
    }
}

fun formatReplayManualForwardPostLabel(seconds: Int): String {
    val clean = sanitizeReplayManualForwardPostSeconds(seconds)
    return formatReplaySurgeSpanSeconds(clean)
}

fun formatReplayCleanupMaxBytesLabel(bytes: Long): String {
    val clean = bytes.coerceAtLeast(0L)
    return when {
        clean == 0L -> "不限制"
        clean % ReplayCleanupPolicy.GB == 0L -> "${clean / ReplayCleanupPolicy.GB} GB"
        else -> String.format(java.util.Locale.ROOT, "%.1f GB", clean.toDouble() / ReplayCleanupPolicy.GB)
    }
}

fun formatReplayCleanupMaxAgeLabel(days: Int): String {
    val clean = days.coerceIn(0, ReplayCleanupPolicy.MAX_AGE_DAYS)
    return if (clean == 0) "不限制" else "$clean 天"
}

fun sanitizeSegmentMinutes(minutes: Int): Int =
    if (minutes == SEGMENT_NEVER) SEGMENT_NEVER
    else minutes.coerceIn(MonitorConfig.MIN_SEGMENT_MINUTES, MonitorConfig.MAX_SEGMENT_MINUTES)

fun sanitizePerRoomSegmentMinutes(minutes: Int): Int =
    if (minutes == SEGMENT_INHERIT) SEGMENT_INHERIT else sanitizeSegmentMinutes(minutes)

fun effectiveSegmentMinutes(perRoom: Int, global: Int): Int =
    sanitizeSegmentMinutes(if (perRoom == SEGMENT_INHERIT) global else perRoom)

fun resolveSegmentMillis(minutes: Int): Long {
    val clean = sanitizeSegmentMinutes(minutes)
    return if (clean == SEGMENT_NEVER) Long.MAX_VALUE else clean.toLong() * 60_000L
}

/** 仅按时长切段，不设单段字节大小上限。 */
fun resolveMaxSegmentBytes(minutes: Int): Long = Long.MAX_VALUE

fun formatSegmentMinutesLabel(
    minutes: Int,
    inheritLabel: String = "跟随全局默认",
): String = when (minutes) {
    SEGMENT_INHERIT -> inheritLabel
    SEGMENT_NEVER -> "不切割"
    else -> "${sanitizeSegmentMinutes(minutes)} 分钟"
}

fun sanitizePerRoomRecordDanmaku(value: Int): Int = when (value) {
    DANMAKU_INHERIT -> DANMAKU_INHERIT
    DANMAKU_OFF -> DANMAKU_OFF
    else -> DANMAKU_ON
}

fun effectiveRecordDanmaku(perRoom: Int, global: Boolean): Boolean =
    when (val room = sanitizePerRoomRecordDanmaku(perRoom)) {
        DANMAKU_INHERIT -> global
        else -> room == DANMAKU_ON
    }

fun sanitizePerRoomSwitch(value: Int): Int = when (value) {
    SWITCH_OFF -> SWITCH_OFF
    SWITCH_ON -> SWITCH_ON
    else -> INHERIT_SWITCH
}

/** 房间级开关的生效值：房间没设就跟全局。 */
fun effectiveSwitch(perRoom: Int, global: Boolean): Boolean =
    when (sanitizePerRoomSwitch(perRoom)) {
        SWITCH_ON -> true
        SWITCH_OFF -> false
        else -> global
    }


/** 0 表示不设软件上限；损坏的负值不得意外放开并发。 */
fun sanitizeConcurrency(value: Int, maximum: Int, default: Int): Int = when {
    value == MonitorConfig.UNLIMITED_CONCURRENCY -> value
    value < 0 -> default
    else -> value.coerceAtMost(maximum)
}
