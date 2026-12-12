package com.liverec.desktop.ui

import com.liverec.desktop.recorder.SessionSummary
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.ui.i18n.LibraryStrings
import com.liverec.desktop.ui.i18n.localizedDurationText
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 录播媒体库的两级分组：**房间 → 该房间的场次**。
 *
 * 逐字移植自移动端 `ui/FileGroups.kt`，只换掉了包名和格式化调用。
 *
 * ## ★ 分组键是「平台 + 房间号」，不是 `Streamer.id`
 *
 * `Streamer.id` 是 `UUID.randomUUID()`。用它分组会在三种**很常见**的情况下丢分组：
 *
 * 1. **手动录制的房间不在监控列表里**，压根没有 id —— 这些场次会各自成为孤组；
 * 2. 用户「删掉监控再重加」，同一个房间换了一个新 UUID，历史录制全部脱离新组；
 * 3. 同一个房间被加了两次监控（不同 UUID），录出来的场次会分到两个组里。
 *
 * 而 `平台:房间号` 是房间本身的属性，和用户怎么操作监控列表无关。
 *
 * ## 排序规则（两条都是刻意的）
 *
 * - **组间**按「该组最近一场」降序：用户最关心的永远是「我刚录的那个房间」；
 * - **组内**按开始时间降序：新的在上面。
 *
 * 纯函数，零 Compose / 零 Android 依赖 —— 分组是最容易写错、又最难在界面上
 * 观察的东西（20 个房间录上几十场之后才看得出顺序不对），必须能打表测。
 */
data class RoomGroup(
    /** `平台key:房间号`。同时是 LazyColumn 的 key 和展开状态的存储键。 */
    val key: String,
    val platformKey: String,
    val roomId: String,
    /** 组内场次，**按开始时间降序**（新的在前）。至少一场 —— 空组不会被造出来。 */
    val sessions: List<SessionSummary>,
) {
    /** 最新一场的开始时刻。组间排序用它。 */
    val latestAtMillis: Long get() = sessions.first().startedAtMillis

    val count: Int get() = sessions.size

    /** 这一组占了多少空间。**用 `occupiedBytes`** —— 和页头那个总占用同一个口径。 */
    val occupiedBytes: Long get() = sessions.sumOf { it.occupiedBytes }

    val totalBytes: Long get() = sessions.sumOf { it.totalBytes }
}

/**
 * 把场次按房间分组。
 *
 * 传进来的列表不需要有序，也不需要已经过滤过 —— 这个函数自己排。
 * 传空列表返回空列表（不是「一个空组」）。
 */
fun groupSessions(sessions: List<SessionSummary>): List<RoomGroup> =
    sessions
        .groupBy { roomKeyOf(it) }
        .map { (key, list) ->
            val first = list.first()
            RoomGroup(
                key = key,
                platformKey = first.platformKey,
                roomId = first.roomId,
                // 组内也要排 —— 传进来的顺序是文件系统的返回顺序，不是时间顺序
                sessions = list.sortedByDescending { it.startedAtMillis },
            )
        }
        // 组间按最近一场降序。`sortedByDescending` 是稳定排序，
        // 所以两个房间最新一场时间完全相同时，顺序仍然是可复现的
        .sortedByDescending { it.latestAtMillis }

/**
 * 套用媒体库首页用户的自定义卡片顺序：
 * - [savedOrder] 为空时，原样保留按最近录制时间降序的默认顺序；
 * - 存在自定义顺序时，新出现的未排序房间排在最前（仍按最近录制降序），已记录房间按 [savedOrder] 排列。
 */
fun applyRoomGroupOrder(
    groups: List<RoomGroup>,
    savedOrder: List<String>,
): List<RoomGroup> {
    if (savedOrder.isEmpty() || groups.size <= 1) return groups
    val orderIndex = HashMap<String, Int>(savedOrder.size)
    savedOrder.forEachIndexed { index, key ->
        orderIndex.putIfAbsent(key, index)
    }
    val unpinned = ArrayList<RoomGroup>(groups.size)
    val pinned = ArrayList<RoomGroup>(groups.size)
    for (group in groups) {
        if (group.key in orderIndex) {
            pinned += group
        } else {
            unpinned += group
        }
    }
    if (pinned.isEmpty()) return groups
    pinned.sortBy { orderIndex[it.key] }
    return if (unpinned.isEmpty()) pinned else unpinned + pinned
}


/**
 * 扫盘完成后校正媒体库当前选中的房间。
 *
 * 扫盘未完成时，空的 [groups] 只是暂时状态，必须保留选择；扫盘完成后，
 * 选择的房间若已不存在（包括全库变空）就回到房间列表，避免新录像出现时
 * 被旧选择自动带入场次页。
 */
fun resolveOpenRoomKey(
    selectedKey: String?,
    groups: List<RoomGroup>,
    loaded: Boolean,
): String? = when {
    !loaded -> selectedKey
    selectedKey == null -> null
    groups.any { it.key == selectedKey } -> selectedKey
    else -> null
}

/**
 * 分组标题用哪一场来取名字。**永远是组内最新那一场** ——
 * 主播改过名的话，新的那个才对。
 */
fun RoomGroup.labelSource(): SessionSummary = sessions.first()

/**
 * 这一组是哪个直播间 —— **`平台key:房间号`**。
 *
 * 抽出来是因为它有两个消费点：`groupSessions` 拿它分组，`roomCountTotal` /
 * `roomCountsOf` 拿它数主播。两处各写一遍的话，页头写「3 位主播」而列表画出 2 行
 * 这种事迟早会发生。
 */
fun roomKeyOf(session: SessionSummary): String = "${session.platformKey}:${session.roomId}"

/**
 * 名字后面那个徽标：`12 场`。
 *
 * **只有场次数，没有大小** —— 它挨着名字，是名字的注脚；大小属于下面那行。
 */
fun roomGroupBadge(group: RoomGroup): String = "${group.count} 场"

fun roomGroupBadge(group: RoomGroup, strings: LibraryStrings): String =
    strings.badgeSessionsCount(group.count)

/**
 * 每个平台**有几个主播**（= 有几行）。**不是场次数。**
 *
 * 一个主播录了 30 场，这里应该写 1。
 *
 * 数不出来的平台不出现在表里 —— 表里多一个 0 的话，标签栏上会多出一条「虎牙 0」，
 * 点进去什么都没有，看起来像录制丢了。那些场次仍然算进 [roomCountTotal]。
 */
fun roomCountsOf(sessions: List<SessionSummary>): Map<PlatformId, Int> =
    sessions
        .mapNotNull { session -> sessionPlatform(session)?.let { it to roomKeyOf(session) } }
        .groupBy({ it.first }, { it.second })
        // 用 Set 去重：同一个主播录的几十场只能算一个
        .mapValues { (_, keys) -> keys.toSet().size }

/**
 * 「全部」那一档的数字：**一共几位主播**。
 *
 * ① **认不出平台的场次也算**。存量数据里可能有以后删掉的平台，它进不了任何一条标签，
 * 但 `filterSessionsByPlatform(_, null)` 是原样返回的 —— 不算的话就是「全部 1」点进去 2 行。
 *
 * ② **键里带着平台**。抖音和 B 站都可能有房间号 123，而它们是两个人。
 *
 * 这个数必须**恒等于第一级画出来的行数**（`groupSessions().size`）。
 */
fun roomCountTotal(sessions: List<SessionSummary>): Int =
    sessions.map { roomKeyOf(it) }.toSet().size

/**
 * 第一级房间行的第三行：`最近 09-26 14:30 · 时长 1 小时 12 分`。
 *
 * 这个房间正在录的时候调用方**不该调它** —— 那种时候显示「● 正在录制」。
 *
 * 时长为 0 就不显示后半段：正在录的那一场和没正常收尾的场次都会是 0，
 * 显示「时长 0 秒」是句假话。
 */
fun roomGroupRecentLine(group: RoomGroup): String = buildString {
    append("最近 ").append(shortStamp(group.latestAtMillis))
    group.labelSource().meta?.durationMillis?.takeIf { it > 0 }?.let {
        append(" · 时长 ").append(formatDurationText(it))
    }
}

fun roomGroupRecentLine(group: RoomGroup, strings: LibraryStrings): String {
    val stamp = shortStamp(group.latestAtMillis)
    val durationText = group.labelSource().meta?.durationMillis?.takeIf { it > 0 }
        ?.let { localizedDurationText(it, strings) }
    return strings.recentTimeLine(stamp, durationText)
}

/**
 * `MM-dd HH:mm`。**每次调用新建**一个 `SimpleDateFormat`：
 * 它不是线程安全的，而这个仓库已经因为共用格式器出过一次错乱时间戳的事故。
 */
private fun shortStamp(millis: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(millis))

private fun formatDurationText(millis: Long): String {
    val seconds = millis / 1000
    return when {
        seconds >= 3600 -> "%d 小时 %d 分".format(seconds / 3600, (seconds % 3600) / 60)
        seconds >= 60 -> "%d 分 %d 秒".format(seconds / 60, seconds % 60)
        else -> "$seconds 秒"
    }
}

/**
 * 场次属于哪个平台。`platformKey` 是**字符串**（存量数据里可能有以后删掉的平台），
 * 认不出来的返回 `null` —— 那种场次要留在「全部」里看得见。
 */
fun sessionPlatform(session: SessionSummary): PlatformId? = PlatformId.fromKey(session.platformKey)

/**
 * 平台筛选。`platform == null` 是「全部」，原样返回。
 *
 * **在分组之前筛**，不是分组之后 —— 分组键里带着平台，先筛后分组和
 * 先分组后按组筛，结果一样但前者少一遍遍历。
 */
fun filterSessionsByPlatform(
    sessions: List<SessionSummary>,
    platform: PlatformId?,
): List<SessionSummary> =
    if (platform == null) sessions else sessions.filter { it.platformKey == platform.key }
