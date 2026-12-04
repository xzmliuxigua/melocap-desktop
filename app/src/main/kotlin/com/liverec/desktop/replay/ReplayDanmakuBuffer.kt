package com.liverec.desktop.replay

import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.SuperChatLogic
import com.liverec.desktop.platform.PlatformId
import java.io.File
import java.util.TreeSet

/** 按媒体时间轴保留最近的弹幕；不依赖弹幕按时间戳顺序到达。 */
class ReplayDanmakuBuffer(
    windowMillis: Long,
    val sessionPlatform: PlatformId? = null,
    val includeGiftBanners: Boolean = true,
) {
    private class Entry(val item: DanmakuItem, val endAt: Long, val sequence: Long)

    private val lock = Any()
    private val arrivals = LinkedHashSet<Entry>()
    // SC 可以比后入队的普通弹幕活得更久，不能只检查队首是否过期。
    private val byEnd = TreeSet(compareBy<Entry>({ it.endAt }, { it.sequence }))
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
            evictExpired()
            if (arrivals.size > MAX_ITEMS) {
                val oldest = arrivals.iterator()
                byEnd.remove(oldest.next())
                oldest.remove()
            }
        }
    }

    fun bufferedCount(): Int = synchronized(lock) { arrivals.size }

    fun snapshotSlice(sliceStartOutTs: Long, sliceEndOutTs: Long): List<DanmakuItem> {
        if (sliceEndOutTs < sliceStartOutTs) return emptyList()
        val matching = synchronized(lock) {
            arrivals.filter { it.item.atMillis <= sliceEndOutTs && it.endAt >= sliceStartOutTs }
        }
        return matching.sortedBy { it.item.atMillis }.mapNotNull { entry ->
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
    }

    /** 没有可显示的弹幕时不写文件并返回 false；写盘失败交给调用方处理。 */
    fun exportAss(sliceStartOutTs: Long, sliceEndOutTs: Long, targetAss: File): Boolean {
        val items = snapshotSlice(sliceStartOutTs, sliceEndOutTs)
        if (items.isEmpty()) return false
        // ASS 按 PlayRes 缩放；独立回放缓冲没有视频尺寸，使用固定的参考画布。
        val ass = DanmakuExport.toCombinedAss(
            items = items,
            width = 1920,
            height = 1080,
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
    }
}
