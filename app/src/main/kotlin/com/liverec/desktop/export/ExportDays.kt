package com.liverec.desktop.export

import com.liverec.desktop.ui.dayLabel
import com.liverec.desktop.ui.dayStartOf
import java.util.TimeZone

/**
 * 导出作品的「按天隔离」—— 用户要的是相册那样。
 *
 * 分的是**自然日**，不是「距今多少小时」：凌晨 00:30 打开时，23:50 导出的
 * 那一个是**昨天**的。日期逻辑本身在 [com.liverec.desktop.ui.SessionDays]，
 * 这里只是把作品按天归堆 —— 媒体库和导出作品页必须显示同一种日期格式，
 * 两套实现并存的话同一个日子在两页里长成两个样。
 */
data class ExportDay(
    /** 这一天的当地午夜，同时是网格的分组键。 */
    val dayStartMillis: Long,
    /** 这一天里的作品，**按时间降序**。至少一件。 */
    val items: List<ExportLibrary.Item>,
)

internal fun exportDaysOf(
    items: List<ExportLibrary.Item>,
    zone: TimeZone,
): List<ExportDay> {
    if (items.isEmpty()) return emptyList()

    return items
        .groupBy { dayStartOf(it.atMillis, zone) }
        .map { (day, list) ->
            ExportDay(
                dayStartMillis = day,
                items = list.sortedByDescending { it.atMillis },
            )
        }
        .sortedByDescending { it.dayStartMillis }
}

/** 日期标题：今天 / 昨天 / 10-22 周三。与媒体库同一套文案。 */
internal fun exportDayLabel(dayStartMillis: Long, nowMillis: Long, zone: TimeZone): String =
    dayLabel(dayStartMillis, nowMillis, zone)
