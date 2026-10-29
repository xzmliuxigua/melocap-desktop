package com.liverec.desktop.monitor

import com.liverec.desktop.data.Streamer

/**
 * 一帧「开播通知」的判定结果。
 *
 * @property notified 更新后的「已经通知过开播」集合，下一帧要原样传回来。
 * @property fresh 这一帧**新**该发通知的房间。
 * @property settled 这一帧该**撤掉**通知的房间 id。撤掉一个本来就存在那儿的通知
 *   是幂等的，所以多撤几次没有代价 —— 调用方不必自己记账。
 */
data class LiveAlerts(
    val notified: Set<String>,
    val fresh: List<Streamer>,
    val settled: List<String>,
) {
    companion object {
        val NONE = LiveAlerts(emptySet(), emptyList(), emptyList())
    }
}

/**
 * 「只监控、不自动录」的房间开播时该通知谁、该撤掉谁。
 *
 * ## 为什么单独一个纯函数
 *
 * 这段判断有**四路输入**（用户设的只监控、引擎给的相位、正在录的会话、上一帧通知过谁），
 * 组合出来的边界情况比看上去多。这里没有平台依赖，可以在 JVM 上把边界全钉一遍。
 *
 * ## 判定规则
 *
 * 一个房间算「正该挂着开播通知」，当且仅当：**用户设了只监控** 且 **引擎说它开播了**
 * 且 **它现在没在录**。三个条件缺一不可，各自的理由：
 *
 * - **用户设了只监控**：用户当场把开关关掉时，下一次轮询之前相位还是 `WATCH_ONLY`，
 *   只靠相位判断的话那条通知会多挂一个轮询周期。加上这一条是**立刻**撤掉。
 * - **引擎说它开播了**：相位就是「现在在播吗」的答案，不去别处再算一遍。
 * - **它现在没在录**：用户点了通知上的「立即录制」之后，房间**仍然**是
 *   `WATCH_ONLY`（引擎在录制期间根本不轮询它），所以少了这一条，
 *   那条「开播了，去录制」的通知会一直挂在栏里 —— 挂在用户**正在录的那个房间**上面。
 *
 * ## 为什么「撤销」不把它从 [LiveAlerts.notified] 里删掉
 *
 * 这是这个函数里唯一一处反直觉的地方，写清楚免得以后被「顺手简化」：
 *
 * 用户在录制中途停在 `notified` 里、只是通知被撤掉。这样**录制结束后不会立刻又弹一次**——
 * 那个房间还好端端地在播，相位回到 `WATCH_ONLY`，而它已经在 `notified` 里，
 * 所以不会变成 [LiveAlerts.fresh]。用户刚按下停止就被问「要不要录」是纯粹的骚扰。
 *
 * 只有**真的下播**（相位不再是 `WATCH_ONLY`）才会把它移出 [LiveAlerts.notified]，
 * 于是下次开播会重新通知一次 —— 那才是这条通知存在的意义。
 *
 * ## 为什么 `CHECKING` 不算下播
 *
 * 引擎每轮 `checkOne` 都先把相位写成 `CHECKING`、查完再写回 `WATCH_ONLY`，
 * 这两帧都会推到这里。`CHECKING` 只意味着「还不知道」，它是一个瞬时的中间态。
 * 把它当成下播的后果：同一场直播**每个轮询周期都重新通知一次**（默认 30 秒）。
 *
 * @param notified 上一帧返回的集合，第一帧传空集。
 * @param streamers 当前的监控列表。
 * @param statuses [MonitorHost.statuses]，按 streamer id 索引。
 * @param recordingKeys 正在录制的 sessionKey 集合（`RecordingSession.key`）。
 */
internal fun liveAlerts(
    notified: Set<String>,
    streamers: List<Streamer>,
    statuses: Map<String, RoomStatus>,
    recordingKeys: Set<String>,
): LiveAlerts {
    // 用户设了只监控、而且引擎说它现在开着播的那些房间
    val liveWatchOnly = streamers.filter {
        !it.autoRecord && statuses[it.id]?.phase == MonitorPhase.WATCH_ONLY
    }

    // 检测中的过渡帧。引擎每轮 checkOne 都先写 CHECKING、查完再写回 WATCH_ONLY，
    // 两帧都会推到这里。它只意味着「还不知道」，不是下播：
    // 当成下播的话，同一场直播每个轮询周期都会重新通知一次
    val checkingIds = streamers.filter {
        !it.autoRecord && statuses[it.id]?.phase == MonitorPhase.CHECKING
    }.mapTo(mutableSetOf()) { it.id }

    // 仍然当作「还在播」的：已确认在播 + 检测中
    val liveIds = liveWatchOnly.mapTo(mutableSetOf()) { it.id } + checkingIds

    // 「这一帧该有通知」的集合：在播、只监控、**没在录**
    val wantAlert = liveWatchOnly.filterNot { it.sessionKey in recordingKeys }

    val fresh = wantAlert.filterNot { it.id in notified }
    // 从这一帧起算的「已通知过」：只保留还在只监控且在播（或检测中）的。
    // 正在录的那些**留在这里**（虽然通知已经撤了），见上面的说明
    val notifiedNext = (notified + fresh.map { it.id }).intersect(liveIds)
    val wantIds = wantAlert.mapTo(mutableSetOf()) { it.id }

    return LiveAlerts(
        notified = notifiedNext,
        fresh = fresh,
        // 检测中不撤通知：下一帧就知道结果了，中间闪一下只会让弹窗反复关了又开
        settled = (notified + fresh.map { it.id }).filterNot { it in wantIds || it in checkingIds },
    )
}
