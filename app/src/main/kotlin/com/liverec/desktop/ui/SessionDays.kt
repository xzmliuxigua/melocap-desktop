package com.liverec.desktop.ui

import com.liverec.desktop.recorder.SessionSummary
import com.liverec.desktop.ui.i18n.LibraryStrings
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 录播媒体库第二级的「按天隔离」—— 用户原话「每一天，不同的一天要隔离开，就像相册那样」。
 *
 * 逐字移植自移动端 `ui/SessionDays.kt`。
 *
 * ## 为什么分的是**自然日**，不是「距今多少小时」
 *
 * 「今天」在相册这个语境里指的是自然日：凌晨 00:30 打开时，23:50 录的那一场
 * 是**昨天**的。按 `24 小时` 或者 `millis / 86400000` 分都会把它算成「今天」——
 * 除以一天的毫秒数甚至更糟：它按 **UTC** 切，于是东八区用户的「一天」从早上 8 点开始。
 *
 * ## 时区是**参数**，不是环境
 *
 * 写成读设备默认值的话，这个文件就没法测了 —— 测试的成败取决于跑它的那台机器。
 * 所以 [TimeZone] 一路传进来，生产代码传 `TimeZone.getDefault()`。
 */
data class SessionDay(
    /** 这一天的当地午夜。**同时是 LazyVerticalGrid 的分组键。** */
    val dayStartMillis: Long,
    /** 这一天里的场次，**按开始时间降序**。至少一场。 */
    val sessions: List<SessionSummary>,
) {
    val count: Int get() = sessions.size
}

/**
 * 把场次按自然日分组。
 *
 * 传进来的列表不需要有序 —— 这个函数自己排两边（天内、天之间）。
 * 传空列表返回空列表（不是「一天空组」）。
 */
fun groupSessionsByDay(
    sessions: List<SessionSummary>,
    zone: TimeZone,
): List<SessionDay> =
    sessions
        .groupBy { dayStartOf(it.startedAtMillis, zone) }
        .map { (day, list) ->
            SessionDay(
                dayStartMillis = day,
                // 天内也要排：传进来的顺序是文件系统的返回顺序，不是时间顺序
                sessions = list.sortedByDescending { it.startedAtMillis },
            )
        }
        // 天之间倒序 —— 和这一页其它地方一致，新的在上面
        .sortedByDescending { it.dayStartMillis }

/**
 * [millis] 所在那一天的当地午夜。
 *
 * 逐个字段清零而不是 `millis - millis % 86400000`：后者按 UTC 切。
 */
fun dayStartOf(millis: Long, zone: TimeZone): Long =
    Calendar.getInstance(zone).apply {
        timeInMillis = millis
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

/**
 * 这一天的标题：`今天` / `昨天` / `10-05 周一` / `2025-12-31 周三`。
 *
 * ## 「昨天」也是自然日
 *
 * [nowMillis] 所在那一天的前一天，用 `Calendar.add(DAY_OF_YEAR, -1)` 算 ——
 * 「减去 86400000 毫秒」在 DST 切换的那一天会算错（那天只有 23 小时）。
 *
 * ## 不是今年才带年份
 *
 * 「12-31 周三」在一月看还行，七月看到就得自己猜是哪一年。
 *
 * ## 星期几是拼出来的，不走 `SimpleDateFormat`
 *
 * `SimpleDateFormat("EEEE")` 给出的是**设备语言**的星期名，而这个 App 的界面全是中文。
 */
fun dayLabel(dayStartMillis: Long, nowMillis: Long, zone: TimeZone): String {
    val today = dayStartOf(nowMillis, zone)
    if (dayStartMillis == today) return "今天"

    val yesterday = Calendar.getInstance(zone).apply {
        timeInMillis = today
        add(Calendar.DAY_OF_YEAR, -1)
    }.timeInMillis
    if (dayStartMillis == yesterday) return "昨天"

    val day = Calendar.getInstance(zone).apply { timeInMillis = dayStartMillis }
    val now = Calendar.getInstance(zone).apply { timeInMillis = nowMillis }
    val monthDay = SimpleDateFormat("MM-dd", Locale.US).format(Date(dayStartMillis))
    val prefix = if (day.get(Calendar.YEAR) == now.get(Calendar.YEAR)) {
        monthDay
    } else {
        "${day.get(Calendar.YEAR)}-$monthDay"
    }
    return "$prefix ${WEEKDAYS[day.get(Calendar.DAY_OF_WEEK) - 1]}"
}

fun dayLabel(
    dayStartMillis: Long,
    nowMillis: Long,
    zone: TimeZone,
    strings: LibraryStrings,
): String {
    val today = dayStartOf(nowMillis, zone)
    if (dayStartMillis == today) return strings.dayToday

    val yesterday = Calendar.getInstance(zone).apply {
        timeInMillis = today
        add(Calendar.DAY_OF_YEAR, -1)
    }.timeInMillis
    if (dayStartMillis == yesterday) return strings.dayYesterday

    val day = Calendar.getInstance(zone).apply { timeInMillis = dayStartMillis }
    val now = Calendar.getInstance(zone).apply { timeInMillis = nowMillis }
    val monthDay = SimpleDateFormat("MM-dd", Locale.US).format(Date(dayStartMillis))
    val prefix = if (day.get(Calendar.YEAR) == now.get(Calendar.YEAR)) {
        monthDay
    } else {
        "${day.get(Calendar.YEAR)}-$monthDay"
    }
    val weekdays = strings.weekdays.takeIf { it.size == 7 } ?: WEEKDAYS
    return "$prefix ${weekdays[day.get(Calendar.DAY_OF_WEEK) - 1]}"
}

/**
 * 第二级每一格上那个红色的时间：`21:45`。
 *
 * 这一格已经在某一天的标题下面了，日期是重复的；而用户要的是「时间要显眼一点」。
 */
fun sessionTimeText(millis: Long, zone: TimeZone): String =
    SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = zone }.format(Date(millis))

/**
 * `Calendar.DAY_OF_WEEK` 是 **1 = 周日** 到 7 = 周六，所以下标从 0 开始正好对应这个表。
 * 写成 `Calendar.MONDAY` 起的数组是个常见的差一错误。
 */
private val WEEKDAYS = listOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")
