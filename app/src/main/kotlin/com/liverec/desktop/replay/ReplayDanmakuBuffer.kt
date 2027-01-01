package com.liverec.desktop.replay

import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.SuperChatLogic
import com.liverec.desktop.platform.PlatformId
import java.io.File
import java.util.IdentityHashMap
import java.util.TreeSet

/** 按媒体时间轴保留最近的弹幕；不依赖弹幕按时间戳顺序到达。 */
class ReplayDanmakuBuffer(
    windowMillis: Long,
    val sessionPlatform: PlatformId? = null,
    val includeGiftBanners: Boolean = true,
) {
    /** 两阶段弹幕采集句柄；锁定激增前弹幕与存活 SC，并在续录期间实时抄送新弹幕，避免被滑窗淘汰顶掉。 */
    class PinnedDanmakuCapture internal constructor(
        val preStartOutTs: Long,
    )

    private class Entry(val item: DanmakuItem, val endAt: Long, val sequence: Long)

    private class CaptureState(val preStartOutTs: Long) {
        val entries = ArrayDeque<Entry>()

        fun addBounded(entry: Entry) {
            entries.addLast(entry)
            if (entries.size > MAX_PINNED_ITEMS) {
                entries.removeFirst()
            }
        }
    }

    private val lock = Any()
    private val arrivals = LinkedHashSet<Entry>()
    // SC 可以比后入队的普通弹幕活得更久，不能只检查队首是否过期。
    private val byEnd = TreeSet(compareBy<Entry>({ it.endAt }, { it.sequence }))
    private val activeCaptures = IdentityHashMap<PinnedDanmakuCapture, CaptureState>()
    private var windowMillis = windowMillis.coerceAtLeast(0L)
    private var latestMediaTs = 0L
    private var nextSequence = 0L

    fun updateWindow(windowMillis: Long) {
        synchronized(lock) {
            this.windowMillis = windowMillis.coerceAtLeast(0L)
            evictExpired()
        }
    }

    fun append(item: DanmakuItem) {
        val endAt = if (item.kind == DanmakuKind.SUPER_CHAT) {
            val hold = SuperChatLogic.effectiveHoldMillis(item)
            item.atMillis.coerceAtMost(Long.MAX_VALUE - hold) + hold
        } else {
            item.atMillis
        }
        synchronized(lock) {
            latestMediaTs = maxOf(latestMediaTs, item.atMillis)
            val entry = Entry(item, endAt, nextSequence++)
            arrivals.add(entry)
            byEnd.add(entry)
            for (state in activeCaptures.values) {
                if (entry.endAt >= state.preStartOutTs) {
                    state.addBounded(entry)
                }
            }
            evictExpired()
            if (arrivals.size > MAX_ITEMS) {
                val oldest = arrivals.iterator()
                byEnd.remove(oldest.next())
                oldest.remove()
            }
        }
    }

    fun bufferedCount(): Int = synchronized(lock) { arrivals.size }

    fun beginPinnedCapture(preStartOutTs: Long): PinnedDanmakuCapture = synchronized(lock) {
        val handle = PinnedDanmakuCapture(preStartOutTs)
        val state = CaptureState(preStartOutTs)
        for (entry in arrivals) {
            if (entry.endAt >= preStartOutTs) {
                state.addBounded(entry)
            }
        }
        activeCaptures[handle] = state
        handle
    }

    fun finishPinnedCapture(
        capture: PinnedDanmakuCapture,
        sliceStartOutTs: Long,
        sliceEndOutTs: Long,
    ): List<DanmakuItem> {
        val captured = synchronized(lock) {
            val state = activeCaptures.remove(capture) ?: return emptyList()
            val list = state.entries.toList()
            state.entries.clear()
            list
        }
        return buildSlice(captured, sliceStartOutTs, sliceEndOutTs)
    }

    fun cancelPinnedCapture(capture: PinnedDanmakuCapture) {
        synchronized(lock) {
            activeCaptures.remove(capture)?.entries?.clear()
        }
    }

    fun snapshotSlice(sliceStartOutTs: Long, sliceEndOutTs: Long): List<DanmakuItem> {
        if (sliceEndOutTs < sliceStartOutTs) return emptyList()
        val matching = synchronized(lock) {
            arrivals.filter { it.item.atMillis <= sliceEndOutTs && it.endAt >= sliceStartOutTs }
        }
        return buildSlice(matching, sliceStartOutTs, sliceEndOutTs)
    }

    private fun buildSlice(
        entries: Collection<Entry>,
        sliceStartOutTs: Long,
        sliceEndOutTs: Long,
    ): List<DanmakuItem> {
        if (sliceEndOutTs < sliceStartOutTs) return emptyList()
        return entries
            .asSequence()
            .filter { it.item.atMillis <= sliceEndOutTs && it.endAt >= sliceStartOutTs }
            .sortedWith(compareBy<Entry>({ it.item.atMillis }, { it.sequence }))
            .mapNotNull { entry ->
                val item = entry.item
                val startAt = maxOf(item.atMillis, sliceStartOutTs)
                val at = startAt - sliceStartOutTs
                if (item.kind == DanmakuKind.SUPER_CHAT) {
                    val clippedStart = maxOf(item.atMillis, sliceStartOutTs)
                    val clippedEnd = minOf(entry.endAt, sliceEndOutTs)
                    if (clippedEnd <= clippedStart) return@mapNotNull null
                    item.copy(
                        atMillis = clippedStart - sliceStartOutTs,
                        holdMillis = (clippedEnd - clippedStart).coerceAtLeast(1L),
                    )
                } else {
                    item.copy(atMillis = at)
                }
            }
            .toList()
    }

    /** 没有可显示的弹幕时不写文件并返回 false；写盘失败交给调用方处理。 */
    fun exportAss(
        sliceStartOutTs: Long,
        sliceEndOutTs: Long,
        targetAss: File,
        style: com.liverec.desktop.data.DanmakuStyleConfig = com.liverec.desktop.monitor.MonitorHost.currentConfigOrNull()?.danmakuStyle
            ?: com.liverec.desktop.data.DanmakuStyleConfig(),
    ): Boolean {
        val items = snapshotSlice(sliceStartOutTs, sliceEndOutTs)
        if (items.isEmpty()) return false
        // ASS 按 PlayRes 缩放；独立回放缓冲没有视频尺寸，使用固定的参考画布。
        val ass = DanmakuExport.toCombinedAss(
            items = items,
            width = 1920,
            height = 1080,
            style = style,
            includeGiftBanners = includeGiftBanners,
            sessionPlatform = sessionPlatform,
        )
        if (ass.lineSequence().none { it.startsWith("Dialogue: ") }) return false
        targetAss.writeText(ass, Charsets.UTF_8)
        return true
    }

    fun clear() {
        synchronized(lock) {
            arrivals.clear()
            byEnd.clear()
            activeCaptures.clear()
            latestMediaTs = 0L
            nextSequence = 0L
        }
    }

    private fun evictExpired() {
        val cutoff = (latestMediaTs - windowMillis).coerceAtLeast(Long.MIN_VALUE + MARGIN) - MARGIN
        while (byEnd.isNotEmpty() && byEnd.first().endAt < cutoff) {
            arrivals.remove(byEnd.pollFirst())
        }
    }

    private companion object {
        const val MARGIN = 5_000L
        const val MAX_ITEMS = 120_000
        const val MAX_PINNED_ITEMS = MAX_ITEMS
    }
}
