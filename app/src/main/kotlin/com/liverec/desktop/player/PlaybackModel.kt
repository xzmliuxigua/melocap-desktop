package com.liverec.desktop.player

import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.DanmakuFilterConfig
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.MarkerSource
import com.liverec.desktop.ui.i18n.AppLanguage
import com.liverec.desktop.ui.i18n.I18nCatalog
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 播放器状态机的全部档位与数据结构。
 *
 * ## 为什么这些枚举单独成一个文件
 *
 * 它们是从移动端（`E:\AI\record` 的 `ui/PlaybackGestures.kt`）原样对齐过来的：
 * 档位数值、文案、判定阈值都保持一致，这样两端播同一个文件时行为完全一样。
 * 播放内核（[PlaybackController]）和界面层都只认这里的类型，谁都不自己发明档位。
 *
 * 唯一的取舍：移动端有些枚举带 `@Composable` 按钮组件，桌面端不复用组件，
 * 只保留「档位 + 文案」，按钮在 `PlayerScreen` 里用桌面端的样式重画。
 */

/** 播放器生命周期。和录制侧的 Phase 分开，避免两个状态机互相污染。 */
enum class PlaybackPhase {
    /** 还没打开任何文件 */
    IDLE,

    /** 正在拉起 ffmpeg、等首帧 */
    PREPARING,

    PLAYING,

    PAUSED,

    /** 正常播到结尾 */
    ENDED,

    /** 打开失败或解码进程异常退出 */
    FAILED,
}

/** 主播放器当前实际生效的解码引擎（供属性弹窗与诊断可见）。 */
enum class PlaybackEngineKind {
    NONE,
    LIBMPV,
    FFMPEG,
    FFMPEG_FALLBACK,
}

/**
 * 常规倍速档位。与移动端 `PLAYBACK_SPEED_PRESETS` 完全一致。
 *
 * 为什么是这六个值：低于 0.5 时 `atempo` 会明显失真，高于 2.0 时人声开始发闷，
 * 这两个边界是实测出来的，不是随手定的。
 */
val PLAYBACK_SPEED_PRESETS: List<Float> = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

/** 长按/按住快进时的极速档位（移动端 [PlaybackBoostSpeed] 对齐）。 */
enum class PlaybackBoostSpeed(val multiplier: Float, val label: String) {
    BOOST_2X(2.0f, "2.0x"),
    BOOST_2_5X(2.5f, "2.5x"),
    BOOST_3X(3.0f, "3.0x"),
    BOOST_4X(4.0f, "4.0x"),
}

/** 画面填充方式（对齐移动端 `PlaybackResizeMode`）。 */
enum class PlaybackResizeMode(val label: String) {
    /** 完整显示，可能留黑边 */
    FIT("适应"),
    /** 等比放大到铺满，超出部分裁掉 */
    ZOOM("裁切"),
    /** 拉伸铺满，不保比例 */
    FILL("铺满"),
}

/** 循环模式（对齐移动端 `PlaybackRepeatMode`）。 */
enum class PlaybackRepeatMode(val label: String) {
    OFF("不循环"),
    ALL("列表循环"),
    ONE("单集循环"),
}

/** 时间显示方式（对齐移动端 `PlaybackTimeDisplayMode`）。 */
enum class PlaybackTimeDisplayMode(val label: String) {
    TOTAL("总时长"),
    REMAINING("剩余倒计时"),
}

/** 快退/快进步长（对齐移动端 `PlaybackNudgeStep`，含逐帧档）。 */
enum class PlaybackNudgeStep(
    val millis: Long,
    val minusText: String,
    val plusText: String,
    val buttonText: String,
) {
    STEP_10S(10_000L, "−10 秒", "+10 秒", "10s"),
    STEP_5S(5_000L, "−5 秒", "+5 秒", "5s"),
    STEP_1S(1_000L, "−1 秒", "+1 秒", "1s"),
    STEP_FRAME(40L, "−1 帧", "+1 帧", "帧");

    companion object {
        val DEFAULT = STEP_10S
    }
}

const val MIN_CUSTOM_NUDGE_SECONDS = 1
const val MAX_CUSTOM_NUDGE_SECONDS = 120

private fun normalizePlaybackAsciiDigits(raw: String): String = buildString(raw.length) {
    for (ch in raw) {
        append(
            when (ch) {
                in '０'..'９' -> ('0'.code + (ch.code - '０'.code)).toChar()
                '－' -> '-'
                else -> ch
            },
        )
    }
}

/** 清洗自定义快进/快退步长秒数到合法区间 `1..120`。 */
fun sanitizeCustomNudgeSeconds(seconds: Int): Int =
    seconds.coerceIn(MIN_CUSTOM_NUDGE_SECONDS, MAX_CUSTOM_NUDGE_SECONDS)

/** 解析用户输入的快进/快退秒数；空白或非法文本返回 null，数值自动钳位至 `1..120`。 */
fun parseCustomNudgeSeconds(raw: String): Int? =
    normalizePlaybackAsciiDigits(raw).trim().toIntOrNull()?.let(::sanitizeCustomNudgeSeconds)

/**
 * 播放器快进/快退步长配置：在保持 [PlaybackNudgeStep] 预设完全兼容的基础上，
 * 支持用户自定义任意 `1..120` 秒步长。
 */
data class PlaybackNudgeStepSpec(
    val preset: PlaybackNudgeStep = PlaybackNudgeStep.DEFAULT,
    val customSeconds: Int? = null,
) {
    val isCustom: Boolean get() = customSeconds != null

    val effectiveCustomSeconds: Int?
        get() = customSeconds?.let(::sanitizeCustomNudgeSeconds)

    val millis: Long
        get() = effectiveCustomSeconds?.let { it * 1_000L } ?: preset.millis

    val minusText: String
        get() = effectiveCustomSeconds?.let { "−${it} 秒" } ?: preset.minusText

    val plusText: String
        get() = effectiveCustomSeconds?.let { "+${it} 秒" } ?: preset.plusText

    val buttonText: String
        get() = effectiveCustomSeconds?.let { "${it}s" } ?: preset.buttonText

    fun localizedMinusText(language: AppLanguage): String =
        effectiveCustomSeconds?.let { I18nCatalog.format(language, "−{0} 秒", it) }
            ?: I18nCatalog.tr(language, preset.minusText)

    fun localizedPlusText(language: AppLanguage): String =
        effectiveCustomSeconds?.let { I18nCatalog.format(language, "+{0} 秒", it) }
            ?: I18nCatalog.tr(language, preset.plusText)

    fun localizedButtonText(language: AppLanguage): String =
        effectiveCustomSeconds?.let { "${it}s" }
            ?: if (preset == PlaybackNudgeStep.STEP_FRAME) I18nCatalog.tr(language, "帧") else preset.buttonText

    companion object {
        val DEFAULT = PlaybackNudgeStepSpec(preset = PlaybackNudgeStep.DEFAULT, customSeconds = null)

        fun preset(step: PlaybackNudgeStep): PlaybackNudgeStepSpec =
            PlaybackNudgeStepSpec(preset = step, customSeconds = null)

        fun custom(seconds: Int): PlaybackNudgeStepSpec =
            PlaybackNudgeStepSpec(
                preset = PlaybackNudgeStep.DEFAULT,
                customSeconds = sanitizeCustomNudgeSeconds(seconds),
            )
    }
}

/** 水平镜像开关（对齐移动端 `PlaybackMirrorMode`）。 */
enum class PlaybackMirrorMode(val label: String) {
    NORMAL("正常"),
    MIRRORED("镜像"),
}

/** 画面旋转（对齐移动端 `PlaybackRotation`，90° 步进）。 */
enum class PlaybackRotation(val degrees: Float, val label: String) {
    ROTATION_0(0f, "0°"),
    ROTATION_90(90f, "90°"),
    ROTATION_180(180f, "180°"),
    ROTATION_270(270f, "270°");

    val isActive: Boolean get() = this != ROTATION_0
}

/** 局部放大（对齐移动端 `PlaybackZoomLevel`）。 */
enum class PlaybackZoomLevel(val scale: Float, val label: String, val description: String) {
    ZOOM_100(1.0f, "1.0x", "原画标准"),
    ZOOM_125(1.25f, "1.25x", "轻度放大"),
    ZOOM_150(1.5f, "1.5x", "1.5 倍放大"),
    ZOOM_200(2.0f, "2.0x", "2 倍特写"),
    ZOOM_300(3.0f, "3.0x", "3 倍细节");

    val isActive: Boolean get() = this != ZOOM_100
}

/** 夜间暗光滤镜（对齐移动端 `PlaybackNightFilter`）。 */
enum class PlaybackNightFilter(val dimAlpha: Float, val label: String, val description: String) {
    OFF(0.0f, "护眼", "关闭"),
    DIM_20(0.2f, "微暗", "降低 20% 亮度"),
    DIM_40(0.4f, "夜间", "降低 40% 亮度"),
    DIM_60(0.6f, "极暗", "降低 60% 亮度");

    val isActive: Boolean get() = this != OFF
}

/** 防蓝光暖光滤镜（对齐移动端 `PlaybackWarmFilter`）。 */
enum class PlaybackWarmFilter(val warmAlpha: Float, val label: String, val description: String) {
    OFF(0.0f, "原色", "已关闭"),
    WARM_LOW(0.12f, "微暖", "微暖（过滤弱蓝光）"),
    WARM_MID(0.22f, "暖光", "暖光（过滤中度蓝光）"),
    WARM_DEEP(0.35f, "琥珀", "琥珀（深度琥珀护眼）");

    val isActive: Boolean get() = this != OFF
}

/** 弹幕不透明度（对齐移动端 `DanmakuOpacity`）。 */
enum class DanmakuOpacity(val alpha: Float, val label: String, val description: String) {
    OPACITY_100(1.0f, "100%", "不透明"),
    OPACITY_75(0.75f, "75%", "清晰"),
    OPACITY_50(0.50f, "50%", "半透明"),
    OPACITY_25(0.25f, "25%", "微弱");

    companion object {
        fun nearestFor(alpha: Float): DanmakuOpacity =
            entries.minByOrNull { abs(it.alpha - alpha) } ?: OPACITY_100
    }
}

/** 弹幕占用画面高度（对齐移动端 `DanmakuArea`）。 */
enum class DanmakuArea(val ratio: Float, val label: String, val description: String) {
    FULL(0.8f, "满屏", "80% 满屏"),
    HALF(0.5f, "半屏", "50% 半屏"),
    QUARTER(0.25f, "1/4 屏", "25% 顶栏");

    companion object {
        fun nearestFor(ratio: Float): DanmakuArea =
            entries.minByOrNull { abs(it.ratio - ratio) } ?: FULL
    }
}

/** 弹幕显示区域快捷档位（播放器设置与全局设置共用）。 */
val DANMAKU_AREA_PRESETS: List<Pair<Float, String>> = listOf(
    0.25f to "1/4",
    0.50f to "半屏",
    0.75f to "3/4",
    1.00f to "满屏",
)

/** 弹幕字号缩放快捷档位（均在 [DanmakuStyleConfig.MIN_FONT_SCALE]..[DanmakuStyleConfig.MAX_FONT_SCALE] 内）。 */
val DANMAKU_FONT_SCALE_PRESETS: List<Pair<Float, String>> = listOf(
    0.75f to "0.75x",
    1.00f to "1.0x",
    1.25f to "1.25x",
    1.50f to "1.5x",
    1.80f to "1.8x",
)

/** 弹幕不透明度快捷档位（均在 [DanmakuStyleConfig.MIN_OPACITY]..[DanmakuStyleConfig.MAX_OPACITY] 内）。 */
val DANMAKU_OPACITY_PRESETS: List<Pair<Float, String>> = listOf(
    0.30f to "30%",
    0.50f to "50%",
    0.75f to "75%",
    0.85f to "85%",
    1.00f to "100%",
)

/** 弹幕滚动速度快捷档位（均在 [DanmakuStyleConfig.MIN_SPEED_FACTOR]..[DanmakuStyleConfig.MAX_SPEED_FACTOR] 内）。 */
val DANMAKU_SPEED_PRESETS: List<Pair<Float, String>> = listOf(
    0.60f to "0.6x",
    0.80f to "0.8x",
    1.00f to "1.0x",
    1.25f to "1.25x",
    1.60f to "1.6x",
)

/** 重复弹幕合并窗口快捷档位（毫秒）。 */
val DANMAKU_DUPLICATE_WINDOW_PRESETS_MS: List<Long> = listOf(
    1_000L,
    3_000L,
    5_000L,
    10_000L,
    15_000L,
)

/** 每秒弹幕密度上限快捷档位（0 = 不限）。 */
val DANMAKU_MAX_PER_SECOND_PRESETS: List<Int> = listOf(0, 5, 10, 20, 40, 80)

fun formatDanmakuAreaLabel(areaRatio: Float): String =
    formatDanmakuAreaLabel(areaRatio, AppLanguage.ZH_CN)

fun formatDanmakuAreaLabel(areaRatio: Float, language: AppLanguage): String = when {
    abs(areaRatio - 0.25f) < 0.02f -> "1/4"
    abs(areaRatio - 0.50f) < 0.02f -> I18nCatalog.tr(language, "半屏")
    abs(areaRatio - 0.75f) < 0.02f -> "3/4"
    abs(areaRatio - 1.00f) < 0.02f -> I18nCatalog.tr(language, "满屏")
    else -> "${(areaRatio * 100f).roundToInt()}%"
}

/** 区域读数文案：命中快捷档位时显示 `50% · 半屏`，非快捷档位时显示 `80%`（避免 `80% (80%)` 重复）。 */
fun formatDanmakuAreaReadout(areaRatio: Float): String =
    formatDanmakuAreaReadout(areaRatio, AppLanguage.ZH_CN)

fun formatDanmakuAreaReadout(areaRatio: Float, language: AppLanguage): String {
    val pct = "${(areaRatio * 100f).roundToInt()}%"
    val label = formatDanmakuAreaLabel(areaRatio, language)
    return if (label == pct) pct else "$pct · $label"
}

fun formatDanmakuScaleFactor(scale: Float): String {
    val hundredths = (scale * 100f).roundToInt()
    return when {
        hundredths % 100 == 0 -> "${hundredths / 100}.0x"
        hundredths % 10 == 0 -> String.format(Locale.ROOT, "%.1fx", hundredths / 100.0)
        else -> String.format(Locale.ROOT, "%.2fx", hundredths / 100.0)
    }
}

fun formatDanmakuStyleBrief(style: DanmakuStyleConfig): String =
    formatDanmakuStyleBrief(style, AppLanguage.ZH_CN)

fun formatDanmakuStyleBrief(style: DanmakuStyleConfig, language: AppLanguage): String {
    val clean = style.sanitized()
    val fontPct = (clean.fontScale * 100f).roundToInt()
    val opacityPct = (clean.opacity * 100f).roundToInt()
    if (clean.displayMode == DanmakuDisplayMode.CHAT_STREAM) {
        val widthPct = (clean.chatWidthRatio * 100f).roundToInt()
        return I18nCatalog.format(
            language,
            "右侧聊天流 · {0} · 宽度 {1}% · 字号 {2}% · 透明度 {3}%",
            I18nCatalog.tr(language, clean.chatStyle.label),
            widthPct,
            fontPct,
            opacityPct,
        )
    }
    val areaLabel = formatDanmakuAreaLabel(clean.areaRatio, language)
    val speedLabel = formatDanmakuScaleFactor(clean.speedFactor)
    return I18nCatalog.format(
        language,
        "字号 {0}% · 透明度 {1}% · 区域 {2} · 速度 {3}",
        fontPct,
        opacityPct,
        areaLabel,
        speedLabel,
    )
}

/** 统计当前启用的自定义弹幕过滤项数量（用于快捷徽标与提示）。 */
fun countActiveDanmakuFilters(filter: DanmakuFilterConfig): Int {
    val clean = filter.sanitized()
    var count = 0
    if (clean.blockedKeywords.isNotEmpty()) count++
    if (clean.blockedRegexes.isNotEmpty()) count++
    if (clean.blockedUsers.isNotEmpty()) count++
    if (clean.filterEmoteOnly) count++
    if (clean.filterSymbolOnly) count++
    if (clean.minTextLength > 0 || clean.maxTextLength > 0) count++
    if (clean.maxPerSecond > 0) count++
    if (!clean.allowChat || !clean.allowGift || !clean.allowSuperChat || !clean.allowMember || !clean.allowOther) {
        count++
    }
    return count
}

/** 睡眠定时（对齐移动端 `PlaybackSleepTimer`）。 */
enum class PlaybackSleepTimer(val durationMillis: Long, val label: String) {
    OFF(0L, "定时"),
    MINUTES_15(15 * 60 * 1000L, "15 分"),
    MINUTES_30(30 * 60 * 1000L, "30 分"),
    MINUTES_60(60 * 60 * 1000L, "60 分"),
    END_OF_SEGMENT(0L, "播完");

    val isActive: Boolean get() = this != OFF
}

const val MIN_CUSTOM_SLEEP_MINUTES = 1
const val MAX_CUSTOM_SLEEP_MINUTES = 480

/** 清洗自定义睡眠定时分钟数到合法区间 `1..480`。 */
fun sanitizeCustomSleepMinutes(minutes: Int): Int =
    minutes.coerceIn(MIN_CUSTOM_SLEEP_MINUTES, MAX_CUSTOM_SLEEP_MINUTES)

/** 解析用户输入的睡眠定时分钟数；空白或非法文本返回 null，数值自动钳位至 `1..480`。 */
fun parseCustomSleepMinutes(raw: String): Int? =
    normalizePlaybackAsciiDigits(raw).trim().toIntOrNull()?.let(::sanitizeCustomSleepMinutes)

/** 格式化自定义睡眠定时分钟数标签。 */
fun formatCustomSleepMinutesLabel(minutes: Int): String = "${sanitizeCustomSleepMinutes(minutes)} 分"

/**
 * 播放器睡眠定时配置：在保持 [PlaybackSleepTimer] 预设完全兼容的基础上，
 * 支持用户自定义任意 `1..480` 分钟定时暂停。
 */
data class PlaybackSleepTimerSpec(
    val preset: PlaybackSleepTimer = PlaybackSleepTimer.OFF,
    val customMinutes: Int? = null,
) {
    val isCustom: Boolean get() = customMinutes != null
    val isEndOfSegment: Boolean get() = customMinutes == null && preset == PlaybackSleepTimer.END_OF_SEGMENT
    val isActive: Boolean get() = customMinutes != null || preset.isActive

    val effectiveCustomMinutes: Int?
        get() = customMinutes?.let(::sanitizeCustomSleepMinutes)

    val durationMillis: Long
        get() = effectiveCustomMinutes?.let { it * 60_000L } ?: preset.durationMillis

    val label: String
        get() = effectiveCustomMinutes?.let(::formatCustomSleepMinutesLabel) ?: preset.label

    companion object {
        val OFF = PlaybackSleepTimerSpec(preset = PlaybackSleepTimer.OFF, customMinutes = null)

        fun preset(timer: PlaybackSleepTimer): PlaybackSleepTimerSpec =
            PlaybackSleepTimerSpec(preset = timer, customMinutes = null)

        fun custom(minutes: Int): PlaybackSleepTimerSpec =
            PlaybackSleepTimerSpec(
                preset = PlaybackSleepTimer.OFF,
                customMinutes = sanitizeCustomSleepMinutes(minutes),
            )
    }
}

/**
 * A-B 点循环区间。
 *
 * - [startMs] 为 null 表示未设定起点
 * - [endMs] 为 null 且 [startMs] 非 null 表示「正在等终点 B」
 */
data class PlaybackAbRepeat(
    val startMs: Long? = null,
    val endMs: Long? = null,
) {
    val isActive: Boolean get() = startMs != null && endMs != null && endMs > startMs
    val isSettingEnd: Boolean get() = startMs != null && endMs == null
    val isCleared: Boolean get() = startMs == null && endMs == null
}

/** A-B 循环的最小可用区间。小于这个值的「循环」等于原地抽搐，直接拒绝。 */
const val MIN_AB_REPEAT_SPAN_MS = 500L

/** 点一次 A-B 按钮的结果。 */
sealed class AbRepeatStepResult {
    data class StateChanged(val newState: PlaybackAbRepeat, val hudMessage: String) : AbRepeatStepResult()
    data class Rejected(val reason: String) : AbRepeatStepResult()
}

/**
 * A-B 按钮的三段式状态机，与移动端 `stepAbRepeat` 逐行对齐：
 * 1. 未开启 → 标记当前位置为 A
 * 2. 已标 A → 当前位置比 A 晚至少 500ms 就记为 B 并开启循环，否则拒绝并说明原因
 * 3. 循环中 → 清除
 */
fun stepAbRepeat(
    currentPositionMs: Long,
    totalDurationMs: Long,
    currentState: PlaybackAbRepeat,
): AbRepeatStepResult {
    val safePos = if (totalDurationMs > 0L) {
        currentPositionMs.coerceIn(0L, totalDurationMs)
    } else {
        currentPositionMs.coerceAtLeast(0L)
    }
    return when {
        currentState.isCleared -> {
            AbRepeatStepResult.StateChanged(
                PlaybackAbRepeat(startMs = safePos, endMs = null),
                "已标记起点 A ${formatPlayerClock(safePos)}（播到目标点再按一次定终点 B）",
            )
        }

        currentState.isSettingEnd -> {
            val start = currentState.startMs ?: 0L
            when {
                safePos <= start -> AbRepeatStepResult.Rejected("终点需在起点 ${formatPlayerClock(start)} 之后")
                safePos - start < MIN_AB_REPEAT_SPAN_MS -> AbRepeatStepResult.Rejected("循环区间需大于 0.5 秒")
                else -> AbRepeatStepResult.StateChanged(
                    PlaybackAbRepeat(startMs = start, endMs = safePos),
                    "AB 循环已开启：${formatPlayerClock(start)} ~ ${formatPlayerClock(safePos)}",
                )
            }
        }

        else -> AbRepeatStepResult.StateChanged(PlaybackAbRepeat(), "AB 循环已关闭")
    }
}

/** 位置越过终点 B 时返回应回跳到的 A，否则 null。 */
fun checkAbRepeatLoopTarget(currentPositionMs: Long, state: PlaybackAbRepeat): Long? {
    if (!state.isActive) return null
    val start = state.startMs ?: return null
    val end = state.endMs ?: return null
    return if (currentPositionMs >= end) start else null
}

/** A-B 按钮的标签。 */
fun formatAbRepeatButtonLabel(state: PlaybackAbRepeat): String =
    formatAbRepeatButtonLabel(state, AppLanguage.ZH_CN)

fun formatAbRepeatButtonLabel(state: PlaybackAbRepeat, language: AppLanguage): String = when {
    state.isActive -> I18nCatalog.tr(language, "A-B 循环中")
    state.isSettingEnd -> I18nCatalog.tr(language, "待定终点 B")
    else -> "A-B"
}

/** 媒体库传入原录制时间；须在播放器确认实际可用媒体后完成定位。 */
data class PlaybackMarkerTarget(val id: String, val sourceMillis: Long)

/**
 * 时间轴上的一个书签。
 *
 * [id] 用 UUID 而不是位置，是因为同一毫秒可以合法地存在两个不同用途的标记
 * （虽然 [addBookmark] 有 1 秒防抖，但删除时必须能精确指定是哪一条）。
 */
data class PlaybackBookmark(
    val id: String = UUID.randomUUID().toString(),
    val positionMs: Long,
    val label: String = formatPlayerClock(positionMs),
    val createdAt: Long = System.currentTimeMillis(),
    val source: MarkerSource = MarkerSource.PLAYBACK,
)

private val BOOKMARK_DEFAULT_REGEX = Regex("""^标记\s*#?(\d+)$""")

fun nextBookmarkLabel(list: List<PlaybackBookmark>): String {
    val manual = list.filter { it.source != MarkerSource.AUTO_PEAK }
    val maxIdx = manual.mapNotNull { bm ->
        BOOKMARK_DEFAULT_REGEX.matchEntire(bm.label.trim())?.groupValues?.getOrNull(1)?.toIntOrNull()
    }.maxOrNull() ?: 0
    return "标记 #${maxOf(maxIdx + 1, manual.size + 1)}"
}

/** 加书签：1 秒内重复打点直接忽略，避免手抖连点。 */
fun addBookmark(
    list: List<PlaybackBookmark>,
    positionMs: Long,
    label: String? = null,
    minIntervalMs: Long = 1000L,
    source: MarkerSource = MarkerSource.PLAYBACK,
): List<PlaybackBookmark> {
    val effectivePos = positionMs.coerceAtLeast(0L)
    if (list.any {
            (source == MarkerSource.AUTO_PEAK || it.source != MarkerSource.AUTO_PEAK) &&
                abs(it.positionMs - effectivePos) < minIntervalMs
        }
    ) return list
    val effectiveLabel = label?.trim()?.takeIf { it.isNotEmpty() } ?: formatPlayerClock(effectivePos)
    return (list + PlaybackBookmark(positionMs = effectivePos, label = effectiveLabel, source = source))
        .sortedWith(compareBy<PlaybackBookmark> { it.positionMs }.thenBy { it.createdAt })
}

fun renameBookmark(list: List<PlaybackBookmark>, id: String, newLabel: String): List<PlaybackBookmark> {
    val trimmed = newLabel.trim()
    if (trimmed.isEmpty()) return list
    var changed = false
    val updated = list.map { bm ->
        if (bm.id == id && bm.label != trimmed) {
            changed = true
            val source = if (bm.source == MarkerSource.AUTO_PEAK) MarkerSource.PLAYBACK else bm.source
            bm.copy(label = trimmed, source = source)
        } else bm
    }
    return if (changed) updated else list
}

fun removeBookmark(list: List<PlaybackBookmark>, id: String): List<PlaybackBookmark> =
    list.filterNot { it.id == id }

fun findNearestBookmarkInPixels(
    bookmarks: List<PlaybackBookmark>,
    hoverX: Float,
    durationMillis: Long,
    widthPx: Float,
    hitRadiusPx: Float,
): PlaybackBookmark? {
    if (bookmarks.isEmpty() || durationMillis <= 0L || widthPx <= 0f || hitRadiusPx <= 0f) return null
    var best: PlaybackBookmark? = null
    var bestDistance = Float.MAX_VALUE
    for (bm in bookmarks) {
        val bmX = widthPx * (bm.positionMs.toFloat() / durationMillis.toFloat()).coerceIn(0f, 1f)
        val distance = abs(bmX - hoverX)
        if (distance <= hitRadiusPx && distance < bestDistance) {
            bestDistance = distance
            best = bm
        }
    }
    return best
}

/** 跳到上/下一个书签；[forward] 为 true 时找严格大于 pos+500ms 的最近一条。 */
fun jumpBookmark(list: List<PlaybackBookmark>, currentMs: Long, forward: Boolean): Long? {
    val guard = 500L
    return if (forward) {
        list.firstOrNull { it.positionMs > currentMs + guard }?.positionMs
    } else {
        list.lastOrNull { it.positionMs < currentMs - guard }?.positionMs
    }
}

/**
 * 把书签导出成章节文本，格式与移动端 `formatBookmarkChapters` 一致，
 * 方便直接贴进视频简介或剪辑软件。
 */
fun formatBookmarkChapters(list: List<PlaybackBookmark>): String {
    if (list.isEmpty()) return ""
    return list.sortedBy { it.positionMs }
        .joinToString("\n") { "${formatPlayerClock(it.positionMs)} ${it.label}" }
}

/**
 * 播放器内部的时钟格式化。
 *
 * 不复用 `ui.Format.formatClock`：player 包是底层，不该反向依赖 ui 包。
 * 规则保持一致：不足 1 小时用 `mm:ss`，超过用 `h:mm:ss`。
 */
fun formatPlayerClock(millis: Long): String {
    val safe = millis.coerceAtLeast(0L)
    val totalSeconds = safe / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}

/** 倍速的可读标签，用于控制栏与 HUD。 */
fun formatSpeedLabel(rate: Float): String {
    val rounded = (rate * 100).toInt()
    return if (rounded % 100 == 0) "${rounded / 100}.0×" else "${rounded / 100.0}×"
}
