package com.liverec.desktop.ui.guide

import androidx.compose.ui.graphics.vector.ImageVector
import com.liverec.desktop.ui.NavItem
import com.liverec.desktop.ui.screens.SettingsTab

/**
 * 判断是否应当自动弹出首次新手总览引导。
 *
 * 仅在首次免责声明/托盘须知已确认、且总览引导尚未记录完成或跳过时触发。
 * 负数与 0 均视作「没有记录」，保证损坏或手改配置不会静默吞掉首次引导。
 */
internal fun shouldShowOverviewTour(
    onboardingSeenAtMillis: Long,
    overviewTourSeenAtMillis: Long,
): Boolean = onboardingSeenAtMillis > 0L && overviewTourSeenAtMillis <= 0L

enum class GuideTourId(val storageKey: String) {
    OVERVIEW("overview"),
    ADD_AND_MONITOR("add_and_monitor"),
    ROOM_SETTINGS_AND_LIVE_TOOLS("room_settings_and_live_tools"),
    INSTANT_REPLAY("instant_replay"),
    MULTIVIEW("multiview"),
    LIBRARY_AND_PLAYBACK("library_and_playback"),
    PLAYER_DEEP_DIVE("player_deep_dive"),
    EDITING_AND_EXPORT("editing_and_export"),
    CLIP_EDITOR_WORKBENCH("clip_editor_workbench"),
    DANMAKU("danmaku"),
    SUBTITLE("subtitle"),
    SNIFFER_AND_CHANNELS("sniffer_and_channels"),
    STORAGE_AND_GPU("storage_and_gpu"),
    PLATFORMS_AND_SYNC("platforms_and_sync"),
    POWER_USER_TIPS("power_user_tips"),
}

enum class GuideCategory(val titleKey: String) {
    RECORDING_AND_LIVE("录制与看播"),
    MEDIA_AND_CREATION("回看与剪辑"),
    SUBTITLE_DANMAKU_SNIFFER("字幕、弹幕与抓取"),
    SYSTEM_AND_TIPS("存储、平台与特色技巧"),
}

enum class GuideAnchorId {
    // 侧边导航与底栏
    SIDEBAR_NAV_LIST,
    SIDEBAR_COLLAPSE_TOGGLE,
    NAV_MONITOR,
    NAV_LIBRARY,
    NAV_EDITING,
    NAV_EXPORT,
    NAV_CONVERSION,
    NAV_MULTIVIEW,
    NAV_SETTINGS,
    SIDEBAR_DISK_TELEMETRY,
    SIDEBAR_LANG_THEME_PILLS,

    // 主播监控
    MONITOR_SCHEDULING_TOGGLE,
    MONITOR_TOOLS_MENU,
    MONITOR_INSPECTOR_TOGGLE,
    MONITOR_ADD_STREAMER,
    MONITOR_CONTENT_AREA,

    // 录播媒体库
    LIBRARY_TOP_BAR,
    LIBRARY_RECOVER_ORPHANS,
    LIBRARY_SEARCH_BAR,
    LIBRARY_CONTENT_AREA,

    // 剪辑专区
    EDITING_NEW_PROJECT,
    EDITING_CONTENT_AREA,

    // 导出作品
    EXPORT_OPEN_FOLDER,
    EXPORT_SEARCH_VIEW_BAR,
    EXPORT_CONTENT_AREA,

    // 转码队列
    CONVERSION_TOP_BAR,
    CONVERSION_FILTER_CONCURRENCY_BAR,
    CONVERSION_CONTENT_AREA,

    // 监控室
    MULTIVIEW_TOP_BAR,
    MULTIVIEW_LAYOUT_PICKER,
    MULTIVIEW_SCENES_BUTTON,
    MULTIVIEW_QUALITY_SCALE_GROUP,
    MULTIVIEW_AUTO_MENU,
    MULTIVIEW_AUDIO_CONTROLS,
    MULTIVIEW_POPOUT_BUTTON,
    MULTIVIEW_CANVAS,

    // 系统设置 - 顶栏与录制
    SETTINGS_TOP_GUIDE_BUTTON,
    SETTINGS_CATEGORY_BAR,
    SETTINGS_SECTION_RECORDING_CORE,
    SETTINGS_RECORDING_POLL_ROW,
    SETTINGS_RECORDING_SEGMENT_ROW,
    SETTINGS_RECORDING_CONCURRENCY_ROW,

    // 系统设置 - 即时回放
    SETTINGS_SECTION_REPLAY,
    SETTINGS_REPLAY_BUFFER_CARD,
    SETTINGS_REPLAY_HOTKEY_CARD,
    SETTINGS_REPLAY_SURGE_CARD,
    SETTINGS_REPLAY_ADVANCED_TOGGLE,

    // 系统设置 - 弹幕
    SETTINGS_SECTION_DANMAKU_CORE,
    SETTINGS_DANMAKU_MODE_SWITCH,
    SETTINGS_DANMAKU_PREVIEW_STAGE,
    SETTINGS_SECTION_DANMAKU_STYLE,
    SETTINGS_SECTION_DANMAKU_FILTER,

    // 系统设置 - 语音字幕
    SETTINGS_SECTION_SUBTITLE_MAIN,
    SETTINGS_SUBTITLE_QUICK_GUIDE,
    SETTINGS_SUBTITLE_CORE_ENGINE,
    SETTINGS_SUBTITLE_RUNTIME_STORAGE,
    SETTINGS_SUBTITLE_UNINSTALL_ACTIONS,
    SETTINGS_SUBTITLE_GENERATION_PRIVACY,
    SETTINGS_SUBTITLE_EXPORT,

    // 系统设置 - 存储与硬件
    SETTINGS_SECTION_STORAGE_CLEANUP,
    SETTINGS_SECTION_FILE_NAMING,
    SETTINGS_SECTION_REPLAY_CLEANUP,
    SETTINGS_SECTION_FFMPEG_GPU,
    SETTINGS_GPU_PROBE_BUTTON,

    // 系统设置 - 平台与互通
    SETTINGS_SECTION_PLATFORM_ACCOUNTS,
    SETTINGS_SECTION_BILIBILI_UPLOAD,
    SETTINGS_SECTION_CONFIG_TRANSFER,

    // 系统设置 - 常规与系统
    SETTINGS_SECTION_GENERAL_APPEARANCE,
    SETTINGS_SECTION_GENERAL_GUIDE_HUB,
    SETTINGS_SECTION_GENERAL_PLAYER,
    SETTINGS_SECTION_GENERAL_TRAY,
    SETTINGS_SECTION_GENERAL_LOG,

    // 内置播放器（示例演示与真实播放共用）
    PLAYER_TOP_BAR,
    PLAYER_OVERLAYS_AND_INFO_GROUP,
    PLAYER_SPEED_AB_GROUP,
    PLAYER_DENSITY_GIFT_GROUP,
    PLAYER_DENSITY_GIFT_TOGGLE,
    PLAYER_BOOKMARK_BUTTON,
    PLAYER_CLIP_MARK_BAR,
    PLAYER_CLIP_BUTTON,

    // 剪辑工作台（示例演示与真实草稿共用）
    EDITOR_THREE_COL_STAGE,
    EDITOR_LEFT_PANEL,
    EDITOR_TIMELINE_AREA,
    EDITOR_TIMELINE_DENSITY_GIFTS,
    EDITOR_TOP_OVERLAY_EXPORT_GROUP,
    EDITOR_SHORTCUT_HELP_BUTTON,
}

enum class GuideDemoMode {
    NONE,
    PLAYER,
    CLIP_EDITOR,
}

enum class CoachmarkPlacement {
    AUTO,
    BOTTOM,
    TOP,
    END,
    START,
    CENTER,
}

enum class GuideStartSource {
    AUTO_FIRST_LAUNCH,
    SETTINGS_HUB,
    SETTINGS_INLINE,
    EMPTY_STATE,
}

data class GuideDestination(
    val nav: NavItem,
    val settingsTab: SettingsTab? = null,
    val scrollToAnchor: GuideAnchorId? = null,
    val expandSidebar: Boolean = false,
    val collapseSidebar: Boolean = false,
    val demoMode: GuideDemoMode = GuideDemoMode.NONE,
    val playerOpenDensity: Boolean = false,
    val playerOpenClipBar: Boolean = false,
    val editorOpenSpeechCut: Boolean = false,
)

data class GuideStep(
    val id: String,
    val titleKey: String,
    val descriptionKey: String,
    val tipKey: String? = null,
    val destination: GuideDestination,
    val targetAnchor: GuideAnchorId? = null,
    val fallbackAnchor: GuideAnchorId? = null,
    val preferredPlacement: CoachmarkPlacement = CoachmarkPlacement.AUTO,
)

data class GuideTour(
    val id: GuideTourId,
    val category: GuideCategory?,
    val titleKey: String,
    val summaryKey: String,
    val icon: ImageVector,
    val isAutoOverview: Boolean = false,
    val steps: List<GuideStep>,
)
