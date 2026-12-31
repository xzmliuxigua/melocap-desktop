package com.liverec.desktop.danmaku

import com.liverec.desktop.platform.PlatformId

data class GiftHighlightMarker(
    val id: String,
    val atMillis: Long,
    val endMillis: Long,
    val clipStartMs: Long,
    val clipEndMs: Long,
    val title: String,
    val subtitle: String,
    val totalYuan: Double,
    val eventCount: Int,
    val hasMember: Boolean,
    val hasSuperChat: Boolean,
    val primaryKind: DanmakuKind,
    val iconUrl: String?,
)

data class GiftSessionSummary(
    val giftEventCount: Int = 0,
    val paidGiftYuan: Double = 0.0,
    val memberCount: Int = 0,
    val memberYuan: Double = 0.0,
    val superChatCount: Int = 0,
    val superChatYuan: Double = 0.0,
) {
    val totalPaidYuan: Double
        get() = (paidGiftYuan.toBigDecimal() + memberYuan.toBigDecimal() + superChatYuan.toBigDecimal()).toDouble()
    val hasAny: Boolean get() = giftEventCount > 0 || memberCount > 0 || superChatCount > 0
}

object GiftMarkers {
    const val DEFAULT_MIN_PRICE_RMB = 10
    const val DEFAULT_MERGE_WINDOW_MS = 8_000L
    const val DEFAULT_PRE_ROLL_MS = 10_000L
    const val DEFAULT_POST_ROLL_MS = 20_000L
    const val MIN_CLIP_DURATION_MS = 1_000L

    fun clampClipRange(
        centerStartMs: Long,
        centerEndMs: Long,
        durationMillis: Long,
        preRollMs: Long = DEFAULT_PRE_ROLL_MS,
        postRollMs: Long = DEFAULT_POST_ROLL_MS,
    ): Pair<Long, Long> {
        val limit = if (durationMillis > 0L) durationMillis else Long.MAX_VALUE
        val minDuration = minOf(MIN_CLIP_DURATION_MS, limit)
        var start = (centerStartMs.coerceAtLeast(0L) - preRollMs.coerceAtLeast(0L)).coerceIn(0L, limit)
        var end = addNonNegativeSaturated(centerEndMs, postRollMs.coerceAtLeast(0L)).coerceIn(0L, limit)
        if (end - start < minDuration) {
            end = addNonNegativeSaturated(start, minDuration).coerceAtMost(limit)
            // 到了视频末尾，向前补齐；极短视频最多使用整个视频。
            start = minOf(start, end - minDuration)
        }
        return start to end
    }

    fun extractMarkers(
        items: List<DanmakuItem>,
        durationMillis: Long,
        sessionPlatform: PlatformId? = null,
        minPriceRmb: Int = DEFAULT_MIN_PRICE_RMB,
        mergeWindowMs: Long = DEFAULT_MERGE_WINDOW_MS,
        preRollMs: Long = DEFAULT_PRE_ROLL_MS,
        postRollMs: Long = DEFAULT_POST_ROLL_MS,
    ): List<GiftHighlightMarker> {
        val minCoin = minPriceRmb.coerceAtLeast(0) * 1000L
        val giftEvents = items.asSequence().filter {
            it.kind == DanmakuKind.MEMBER || (it.kind == DanmakuKind.GIFT && it.isGiftBannerEvent(sessionPlatform))
        }
        val candidates = mutableListOf<Candidate>()
        for ((entry, eventCount) in GiftBannerLogic.groupEvents(giftEvents, sessionPlatform)) {
            if (entry.kind != DanmakuKind.MEMBER && entry.totalCoin < minCoin) continue
            val user = entry.user.ifBlank { "观众" }
            val action = if (entry.kind == DanmakuKind.MEMBER) "开通" else "送出"
            val quantity = if (entry.kind == DanmakuKind.GIFT && entry.count > 1) " ×${entry.count}" else ""
            candidates += Candidate(
                atMillis = entry.startMillis,
                // 打点覆盖实际送礼时间，不把横幅动画停留时间算进波峰。
                endMillis = entry.lastUpdateMillis,
                coin = entry.totalCoin,
                eventCount = eventCount,
                kind = entry.kind,
                title = "$user $action ${entry.giftName}$quantity",
                iconUrl = entry.iconUrl,
            )
        }
        for (item in items) {
            if (item.kind != DanmakuKind.SUPER_CHAT) continue
            val coin = item.giftPaidCoin()
            if (coin < minCoin) continue
            val user = item.user.ifBlank { "观众" }
            val message = item.text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
            val title = if (message == null) "$user 的醒目留言" else "$user 的醒目留言：${message.take(40)}"
            candidates += Candidate(item.atMillis, item.atMillis, coin, 1, item.kind, title, item.giftIconUrl())
        }

        val window = mergeWindowMs.coerceAtLeast(0L)
        val waves = mutableListOf<Wave>()
        for (candidate in candidates.sortedBy { it.atMillis }) {
            val last = waves.lastOrNull()
            if (last != null && candidate.atMillis <= addNonNegativeSaturated(last.endMillis, window)) {
                last.add(candidate)
            } else {
                waves += Wave(candidate)
            }
        }
        return waves.map { it.toMarker(durationMillis, preRollMs, postRollMs) }
    }

    /** 按弹幕时间偏移量平移礼物高光打点与预设切片区间，完全移出 `[0, durationMillis]` 的打点会被剔除。 */
    fun shiftMarkers(
        markers: List<GiftHighlightMarker>,
        durationMillis: Long,
        offsetMillis: Long,
        preRollMs: Long = DEFAULT_PRE_ROLL_MS,
        postRollMs: Long = DEFAULT_POST_ROLL_MS,
    ): List<GiftHighlightMarker> {
        if (offsetMillis == 0L || markers.isEmpty() || durationMillis <= 0L) return markers
        return markers.mapNotNull { marker ->
            val shiftedAt = marker.atMillis + offsetMillis
            val shiftedEnd = marker.endMillis + offsetMillis
            if (shiftedEnd < 0L || shiftedAt > durationMillis) return@mapNotNull null
            val clampedAt = shiftedAt.coerceIn(0L, durationMillis)
            val clampedEnd = shiftedEnd.coerceIn(clampedAt, durationMillis)
            val (clipStart, clipEnd) = clampClipRange(clampedAt, clampedEnd, durationMillis, preRollMs, postRollMs)
            marker.copy(
                atMillis = clampedAt,
                endMillis = clampedEnd,
                clipStartMs = clipStart,
                clipEndMs = clipEnd,
            )
        }
    }

    fun summarize(items: List<DanmakuItem>, sessionPlatform: PlatformId? = null): GiftSessionSummary {
        var giftCount = 0
        var giftCoin = 0L
        var memberCount = 0
        var memberCoin = 0L
        var superChatCount = 0
        var superChatCoin = 0L
        for (item in items) {
            when (item.kind) {
                DanmakuKind.GIFT -> if (item.isGiftBannerEvent(sessionPlatform)) {
                    giftCount++
                    giftCoin = addNonNegativeSaturated(giftCoin, item.giftPaidCoin())
                }
                DanmakuKind.MEMBER -> {
                    memberCount++
                    memberCoin = addNonNegativeSaturated(memberCoin, item.giftPaidCoin())
                }
                DanmakuKind.SUPER_CHAT -> {
                    superChatCount++
                    superChatCoin = addNonNegativeSaturated(superChatCoin, item.giftPaidCoin())
                }
                else -> Unit
            }
        }
        return GiftSessionSummary(giftCount, giftCoin / 1000.0, memberCount, memberCoin / 1000.0,
            superChatCount, superChatCoin / 1000.0)
    }

    private data class Candidate(
        val atMillis: Long,
        val endMillis: Long,
        val coin: Long,
        val eventCount: Int,
        val kind: DanmakuKind,
        val title: String,
        val iconUrl: String?,
    )

    private class Wave(first: Candidate) {
        private val atMillis = first.atMillis
        var endMillis = first.endMillis
            private set
        private var coin = first.coin
        private var eventCount = first.eventCount
        private var hasMember = first.kind == DanmakuKind.MEMBER
        private var hasSuperChat = first.kind == DanmakuKind.SUPER_CHAT
        private var primary = first

        fun add(candidate: Candidate) {
            endMillis = maxOf(endMillis, candidate.endMillis)
            coin = addNonNegativeSaturated(coin, candidate.coin)
            eventCount += candidate.eventCount
            hasMember = hasMember || candidate.kind == DanmakuKind.MEMBER
            hasSuperChat = hasSuperChat || candidate.kind == DanmakuKind.SUPER_CHAT
            if (candidate.coin > primary.coin) primary = candidate
        }

        fun toMarker(durationMillis: Long, preRollMs: Long, postRollMs: Long): GiftHighlightMarker {
            val (start, end) = clampClipRange(atMillis, endMillis, durationMillis, preRollMs, postRollMs)
            val yuan = coin / 1000.0
            val amount = GiftBannerLogic.formatYuan(yuan)
            val subtitle = if (amount.isEmpty()) "$eventCount 条事件" else "合计 $amount · $eventCount 条事件"
            return GiftHighlightMarker(
                id = "gift-$atMillis",
                atMillis = atMillis,
                endMillis = endMillis,
                clipStartMs = start,
                clipEndMs = end,
                title = primary.title,
                subtitle = subtitle,
                totalYuan = yuan,
                eventCount = eventCount,
                hasMember = hasMember,
                hasSuperChat = hasSuperChat,
                primaryKind = primary.kind,
                iconUrl = primary.iconUrl,
            )
        }
    }
}
