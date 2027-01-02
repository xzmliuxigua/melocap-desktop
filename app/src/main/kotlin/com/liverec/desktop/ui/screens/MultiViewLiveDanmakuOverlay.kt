package com.liverec.desktop.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liverec.desktop.danmaku.DanmakuChatLayout
import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.danmaku.DanmakuTrack
import com.liverec.desktop.danmaku.EmoteImages
import com.liverec.desktop.danmaku.GiftBannerLogic
import com.liverec.desktop.danmaku.Segment
import com.liverec.desktop.danmaku.SuperChatLogic
import com.liverec.desktop.danmaku.giftIconUrl
import com.liverec.desktop.danmaku.isGiftBannerEvent
import com.liverec.desktop.danmaku.isScrollingDanmaku
import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.data.MultiViewScaleMode
import com.liverec.desktop.multiview.LiveScrollingDanmakuTrack
import com.liverec.desktop.multiview.MultiViewController
import com.liverec.desktop.multiview.MultiViewDanmakuClock
import com.liverec.desktop.multiview.MultiViewLiveDanmakuEvent
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.player.PlaybackResizeMode
import com.liverec.desktop.ui.components.DanmakuChatOverlay
import com.liverec.desktop.ui.player.GiftBannerOverlay
import com.liverec.desktop.ui.player.SuperChatOverlay
import com.liverec.desktop.ui.player.computeDanmakuMetrics
import com.liverec.desktop.ui.player.estimateDanmakuTextWidth
import com.liverec.desktop.ui.theme.DesktopFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jetbrains.skia.Paint as SkiaPaint
import org.jetbrains.skia.Rect as SkiaRect
import kotlin.math.min
import kotlin.math.roundToInt

private const val MAX_LIVE_ASSET_ENTRIES = 192

private fun <V> pruneAssetMap(
    current: Map<String, V>,
    activeKeys: Set<String>,
    maxEntries: Int = MAX_LIVE_ASSET_ENTRIES,
): Map<String, V> {
    if (current.size <= maxEntries) return current
    val out = LinkedHashMap<String, V>(maxEntries)
    // 先保留当前窗口仍被引用的资产，再保留最近插入的资产直到上限
    for ((k, v) in current) {
        if (k in activeKeys && out.size < maxEntries) out[k] = v
    }
    if (out.size < maxEntries) {
        val entries = current.entries.toList()
        for (i in entries.lastIndex downTo 0) {
            if (out.size >= maxEntries) break
            val (k, v) = entries[i]
            if (k !in out) out[k] = v
        }
    }
    return out
}

private fun pruneRequestedSet(
    requested: MutableSet<String>,
    activeKeys: Set<String>,
    maxEntries: Int = MAX_LIVE_ASSET_ENTRIES * 2,
) {
    if (requested.size <= maxEntries) return
    val retained = HashSet<String>(maxEntries)
    for (k in activeKeys) {
        if (k in requested) retained.add(k)
    }
    requested.clear()
    requested.addAll(retained)
}

/**
 * 监控室叶子级双模式实时弹幕浮层：
 * - 直接复用全局 [DanmakuStyleConfig]，完整支持 `SCROLLING`（传统滚动）与 `CHAT_STREAM`（右侧聊天流）；
 * - 独立订阅单格 `danmakuEventsStateFor(slotIndex)`，高弹幕房间不会触发监控室全树重组；
 * - 仅派生视频稳定分辨率 `IntSize`（非 `ManagedSkiaFrame` 引用），杜绝 30~60Hz 全量重组风暴；
 * - 表情/头像/礼物图标通过长生命周期 `snapshotFlow` 异步增量加载并在主线程原子合并，绝不被高频弹幕取消且有界淘汰防泄漏；
 * - 动画时钟仅在有活跃在飞滚动弹幕、入场动效或对应开关启用的活跃卡片时按需运行，空闲零开销。
 */
@Composable
internal fun MultiViewLiveDanmakuOverlay(
    slotIndex: Int,
    streamerId: String?,
    sessionPlatform: PlatformId?,
    danmakuStyle: DanmakuStyleConfig,
    scaleMode: MultiViewScaleMode = MultiViewScaleMode.FIT,
    topHudInsetPx: Float,
    bottomHudInsetPx: Float,
    modifier: Modifier = Modifier,
) {
    val events by MultiViewController.danmakuEventsStateFor(slotIndex)
    if (events.isEmpty()) return

    val frameState = MultiViewController.frameStateFor(slotIndex)
    val frameSize by remember(slotIndex) {
        derivedStateOf {
            frameState.value?.takeIf { it.width > 0 && it.height > 0 }?.let { IntSize(it.width, it.height) }
        }
    }
    val cleanStyle = remember(danmakuStyle) { danmakuStyle.sanitized() }
    val streamKey = streamerId ?: "slot:$slotIndex"
    val latestSlotIndex by rememberUpdatedState(slotIndex)

    val rawItems = remember(events) { events.map { it.item } }
    val scItems = remember(rawItems) { rawItems.filter { it.kind == DanmakuKind.SUPER_CHAT && it.text.isNotBlank() } }
    val giftItems = remember(rawItems, sessionPlatform) { rawItems.filter { it.isGiftBannerEvent(sessionPlatform) } }

    // 增量资产缓存与排轨器按 streamerId 隔离：导播切台/拖拽换格时仅变更 slotIndex，绝不重置在飞弹幕或重复下载表情头像
    var emoteBitmaps by remember(streamKey) { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    var avatarBitmaps by remember(streamKey) { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    var giftIconBitmaps by remember(streamKey) { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }

    LaunchedEffect(streamKey, cleanStyle.displayMode, cleanStyle.chatShowAvatar, sessionPlatform) {
        val uiScope = this
        val requestedEmoteUrls = HashSet<String>()
        val requestedGiftUrls = HashSet<String>()
        val requestedAvatarKeys = HashSet<String>()

        snapshotFlow { MultiViewController.danmakuEventsStateFor(latestSlotIndex).value }.collect { latestEvents ->
            if (latestEvents.isEmpty()) return@collect

            val activeEmoteUrls = HashSet<String>()
            val newEmoteItems = ArrayList<DanmakuItem>()
            for (ev in latestEvents) {
                val item = ev.item
                if (item.emotes.isEmpty()) continue
                var hasUnseen = false
                for (spec in item.emotes.values) {
                    if (spec.url.isNotBlank()) {
                        activeEmoteUrls.add(spec.url)
                        if (requestedEmoteUrls.add(spec.url)) {
                            hasUnseen = true
                        }
                    }
                }
                if (hasUnseen) newEmoteItems += item
            }
            pruneRequestedSet(requestedEmoteUrls, activeEmoteUrls)
            if (emoteBitmaps.size > MAX_LIVE_ASSET_ENTRIES) {
                emoteBitmaps = pruneAssetMap(emoteBitmaps, activeEmoteUrls)
            }
            if (newEmoteItems.isNotEmpty()) {
                val urlsToMark = newEmoteItems.flatMap { it.emotes.values.map { s -> s.url } }.filter { it.isNotBlank() }
                launch {
                    val result = runCatching {
                        EmoteImages.preloadProgressive(newEmoteItems) { snapshot ->
                            if (snapshot.isNotEmpty()) {
                                uiScope.launch {
                                    emoteBitmaps = pruneAssetMap(emoteBitmaps + snapshot, activeEmoteUrls)
                                }
                            }
                        }
                    }
                    if (result.isFailure) {
                        uiScope.launch { requestedEmoteUrls.removeAll(urlsToMark.toSet()) }
                    }
                }
            }

            if (cleanStyle.displayMode == DanmakuDisplayMode.SCROLLING) {
                val activeGiftUrls = HashSet<String>()
                val newGiftUrls = ArrayList<String>()
                for (ev in latestEvents) {
                    val url = ev.item.giftIconUrl() ?: continue
                    activeGiftUrls.add(url)
                    if (requestedGiftUrls.add(url)) newGiftUrls += url
                }
                pruneRequestedSet(requestedGiftUrls, activeGiftUrls)
                if (giftIconBitmaps.size > MAX_LIVE_ASSET_ENTRIES) {
                    giftIconBitmaps = pruneAssetMap(giftIconBitmaps, activeGiftUrls)
                }
                if (newGiftUrls.isNotEmpty()) {
                    launch {
                        val result = runCatching {
                            EmoteImages.preloadProgressiveUrls(newGiftUrls) { snapshot ->
                                if (snapshot.isNotEmpty()) {
                                    uiScope.launch {
                                        giftIconBitmaps = pruneAssetMap(giftIconBitmaps + snapshot, activeGiftUrls)
                                    }
                                }
                            }
                        }
                        if (result.isFailure) {
                            uiScope.launch { requestedGiftUrls.removeAll(newGiftUrls.toSet()) }
                        }
                    }
                }
            }

            if (cleanStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM && cleanStyle.chatShowAvatar) {
                val activeAvatarKeys = HashSet<String>()
                val newAvatarItems = ArrayList<DanmakuItem>()
                val newKeys = ArrayList<String>()
                for (ev in latestEvents) {
                    val item = ev.item
                    val face = item.userFaceUrl?.trim().orEmpty()
                    val key = when {
                        face.isNotEmpty() -> {
                            EmoteImages.normalizeChatAvatarUrl(face)?.also { activeAvatarKeys.add(it) }
                            "url:$face"
                        }
                        sessionPlatform == PlatformId.BILIBILI && item.uid > 0L -> {
                            val uidKey = "uid:${item.uid}"
                            activeAvatarKeys.add(uidKey)
                            uidKey
                        }
                        else -> null
                    } ?: continue
                    activeAvatarKeys.add(key)
                    if (requestedAvatarKeys.add(key)) {
                        newAvatarItems += item
                        newKeys += key
                    }
                }
                pruneRequestedSet(requestedAvatarKeys, activeAvatarKeys)
                if (avatarBitmaps.size > MAX_LIVE_ASSET_ENTRIES) {
                    avatarBitmaps = pruneAssetMap(avatarBitmaps, activeAvatarKeys)
                }
                if (newAvatarItems.isNotEmpty()) {
                    launch {
                        val result = runCatching {
                            EmoteImages.preloadProgressiveChatAvatarsForItems(
                                items = newAvatarItems,
                                sessionPlatform = sessionPlatform,
                            ) { snapshot ->
                                if (snapshot.isNotEmpty()) {
                                    uiScope.launch {
                                        avatarBitmaps = pruneAssetMap(avatarBitmaps + snapshot, activeAvatarKeys)
                                    }
                                }
                            }
                        }
                        if (result.isFailure) {
                            uiScope.launch { requestedAvatarKeys.removeAll(newKeys.toSet()) }
                        }
                    }
                }
            }
        }
    }

    val scrollTrack = remember(streamKey, cleanStyle.displayMode) {
        LiveScrollingDanmakuTrack()
    }
    var clockMs by remember(streamKey) { mutableLongStateOf(MultiViewDanmakuClock.nowMillis()) }
    var bucketClockMs by remember(streamKey) { mutableLongStateOf((clockMs / 250L) * 250L) }

    val travelMillis = remember(cleanStyle.speedFactor) { DanmakuLayout.travelMillisFor(cleanStyle.speedFactor) }
    val chatWindowMillis = remember(cleanStyle.speedFactor) { DanmakuChatLayout.windowMillisFor(cleanStyle.speedFactor) }
    val enterAnimMillis = remember(cleanStyle.effectiveChatEnterAnim) {
        DanmakuChatLayout.enterAnimMillisFor(cleanStyle.effectiveChatEnterAnim)
    }

    // 仅在存在对应开关启用的活跃滚动弹幕、入场动效或活跃卡片时运行帧时钟，空闲时自动挂起零开销
    LaunchedEffect(
        events,
        cleanStyle.displayMode,
        cleanStyle.showNormal,
        cleanStyle.showSuperChat,
        travelMillis,
        chatWindowMillis,
        enterAnimMillis,
        sessionPlatform,
    ) {
        val updateClock: (Long) -> Unit = { now ->
            clockMs = now
            val nextBucket = (now / 250L) * 250L
            if (nextBucket != bucketClockMs) {
                bucketClockMs = nextBucket
            }
        }
        updateClock(MultiViewDanmakuClock.nowMillis())

        val lastScrollingAt = events.lastOrNull { it.item.isScrollingDanmaku(sessionPlatform) }?.item?.atMillis
            ?: Long.MIN_VALUE

        fun hasActiveSc(now: Long): Boolean =
            cleanStyle.showSuperChat &&
                scItems.any { now < it.atMillis + SuperChatLogic.effectiveHoldMillis(it) + 1_000L }

        fun hasActiveGift(now: Long): Boolean =
            cleanStyle.displayMode == DanmakuDisplayMode.SCROLLING &&
                giftItems.any { item ->
                    val hold = GiftBannerLogic.holdMillisFor(item.gift?.priceYuan ?: 0.0, item.gift?.guardLevel ?: 0)
                    now < item.atMillis + hold + 1_500L
                }

        while (isActive) {
            val now = MultiViewDanmakuClock.nowMillis()
            updateClock(now)

            if (cleanStyle.displayMode == DanmakuDisplayMode.SCROLLING) {
                val stillScrolling = cleanStyle.showNormal && (
                    (lastScrollingAt != Long.MIN_VALUE && now - lastScrollingAt <= travelMillis + 300L) ||
                        scrollTrack.hasActiveItems(now)
                    )
                if (stillScrolling) {
                    withFrameNanos { updateClock(MultiViewDanmakuClock.nowMillis()) }
                } else if (hasActiveSc(now) || hasActiveGift(now)) {
                    delay(250L)
                } else {
                    break
                }
            } else {
                val newestAt = events.lastOrNull()?.item?.atMillis ?: Long.MIN_VALUE
                val inEnterAnim = newestAt != Long.MIN_VALUE && now - newestAt <= enterAnimMillis + 150L
                val inChatWindow = newestAt != Long.MIN_VALUE && now - newestAt <= chatWindowMillis + 500L
                when {
                    inEnterAnim -> withFrameNanos { updateClock(MultiViewDanmakuClock.nowMillis()) }
                    inChatWindow || hasActiveSc(now) -> delay(250L)
                    else -> break
                }
            }
        }
    }

    BoxWithConstraints(modifier = modifier) {
        if (!constraints.hasBoundedWidth || !constraints.hasBoundedHeight) return@BoxWithConstraints
        val cw = constraints.maxWidth.toFloat()
        val ch = constraints.maxHeight.toFloat()
        if (cw <= 1f || ch <= 1f) return@BoxWithConstraints

        val activeFrameSize = frameSize
        val viewportRect: Rect
        val effW: Int
        val effH: Int
        if (scaleMode == MultiViewScaleMode.COVER) {
            // 铺满裁切模式（去黑边）：弹幕直接覆盖整格可视区域，不再缩回中心黑边内框
            viewportRect = Rect(0f, 0f, cw, ch)
            effW = cw.roundToInt().coerceAtLeast(1)
            effH = ch.roundToInt().coerceAtLeast(1)
        } else if (activeFrameSize != null) {
            val scale = min(cw / activeFrameSize.width.toFloat(), ch / activeFrameSize.height.toFloat())
            val dw = (activeFrameSize.width * scale).coerceAtLeast(1f)
            val dh = (activeFrameSize.height * scale).coerceAtLeast(1f)
            val ox = (cw - dw) / 2f
            val oy = (ch - dh) / 2f
            viewportRect = Rect(ox, oy, ox + dw, oy + dh)
            effW = activeFrameSize.width
            effH = activeFrameSize.height
        } else {
            viewportRect = Rect(0f, 0f, cw, ch)
            effW = cw.roundToInt().coerceAtLeast(1)
            effH = ch.roundToInt().coerceAtLeast(1)
        }

        val density = LocalDensity.current
        // 小格（3×3 / 1+5 副格）双模式可读性保护；大格/单画面/聚焦态严格保持全局设置原样
        val adaptedStyle = remember(cleanStyle, viewportRect.width, viewportRect.height, density.density) {
            when {
                cleanStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM && viewportRect.width < 520f -> {
                    cleanStyle.copy(
                        chatWidthRatio = maxOf(cleanStyle.chatWidthRatio, (180f / viewportRect.width).coerceAtMost(0.46f)),
                        fontScale = maxOf(cleanStyle.fontScale, 0.9f),
                    ).sanitized()
                }
                cleanStyle.displayMode == DanmakuDisplayMode.SCROLLING && viewportRect.height < 360f -> {
                    val minReadablePx = with(density) { 11.dp.toPx() }
                    val basePx = DanmakuLayout.fontSizeFor(viewportRect.height, cleanStyle.fontScale)
                    if (basePx in 0.01f..<minReadablePx) {
                        val boostedScale = (cleanStyle.fontScale * (minReadablePx / basePx))
                            .coerceAtMost(DanmakuStyleConfig.MAX_FONT_SCALE)
                        cleanStyle.copy(fontScale = boostedScale).sanitized()
                    } else {
                        cleanStyle
                    }
                }
                else -> cleanStyle
            }
        }

        if (adaptedStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM) {
            DanmakuChatOverlay(
                items = rawItems,
                playheadMsProvider = { clockMs },
                viewportRect = viewportRect,
                style = adaptedStyle,
                emoteBitmaps = emoteBitmaps,
                avatarBitmaps = avatarBitmaps,
                sessionPlatform = sessionPlatform,
                includeGifts = adaptedStyle.chatShowGifts,
                showSampleWhenEmpty = false,
                modifier = Modifier.fillMaxSize(),
            )
            if (adaptedStyle.showSuperChat && scItems.isNotEmpty()) {
                SuperChatOverlay(
                    items = scItems,
                    videoWidth = effW,
                    videoHeight = effH,
                    positionMillis = bucketClockMs,
                    resizeMode = PlaybackResizeMode.FIT,
                    extraBottomInsetPx = bottomHudInsetPx,
                    style = adaptedStyle,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else {
            if (adaptedStyle.showNormal) {
                LiveScrollingDanmakuCanvas(
                    events = events,
                    scrollTrack = scrollTrack,
                    nowMillisProvider = { clockMs },
                    viewportRect = viewportRect,
                    style = adaptedStyle,
                    topHudInsetPx = topHudInsetPx,
                    emoteBitmaps = emoteBitmaps,
                    sessionPlatform = sessionPlatform,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (adaptedStyle.showSuperChat && scItems.isNotEmpty()) {
                SuperChatOverlay(
                    items = scItems,
                    videoWidth = effW,
                    videoHeight = effH,
                    positionMillis = bucketClockMs,
                    resizeMode = PlaybackResizeMode.FIT,
                    extraBottomInsetPx = bottomHudInsetPx,
                    style = adaptedStyle,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (giftItems.isNotEmpty()) {
                GiftBannerOverlay(
                    items = giftItems,
                    videoWidth = effW,
                    videoHeight = effH,
                    positionMillis = bucketClockMs,
                    giftIconBitmaps = giftIconBitmaps,
                    sessionPlatform = sessionPlatform,
                    extraBottomInsetPx = bottomHudInsetPx,
                    danmakuStyle = adaptedStyle,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

private class LiveTextLayoutCache(
    private val textMeasurer: androidx.compose.ui.text.TextMeasurer,
    private val textStyle: TextStyle,
    private val maxEntries: Int = 256,
) {
    private val cache = object : LinkedHashMap<String, TextLayoutResult>(maxEntries + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TextLayoutResult>?): Boolean =
            size > maxEntries
    }

    val lineHeightPx: Float = getOrMeasure("汉").size.height.toFloat()

    fun getOrMeasure(text: String): TextLayoutResult {
        cache[text]?.let { return it }
        val measured = textMeasurer.measure(text, textStyle)
        cache[text] = measured
        return measured
    }
}

@Composable
private fun LiveScrollingDanmakuCanvas(
    events: List<MultiViewLiveDanmakuEvent>,
    scrollTrack: LiveScrollingDanmakuTrack,
    nowMillisProvider: () -> Long,
    viewportRect: Rect,
    style: DanmakuStyleConfig,
    topHudInsetPx: Float,
    emoteBitmaps: Map<String, ImageBitmap>,
    sessionPlatform: PlatformId?,
    modifier: Modifier = Modifier,
) {
    val metrics = remember(viewportRect, style) {
        computeDanmakuMetrics(viewportRect, style)
    }
    val dx = viewportRect.left
    val dy = viewportRect.top
    val dw = viewportRect.width
    val dh = viewportRect.height
    if (dw <= 0f || dh <= 0f) return

    val density = LocalDensity.current
    val fontSp = with(density) { metrics.fontSizePx.toSp() }
    val topInsetInsideView = (topHudInsetPx - dy).coerceAtLeast(0f)
    val effectiveTopMargin = maxOf(metrics.topMarginPx, topInsetInsideView)
    val effectiveLaneCount = remember(dh, metrics.laneHeightPx, style.areaRatio, effectiveTopMargin, metrics.laneCount) {
        if (effectiveTopMargin > metrics.topMarginPx + 0.01f) {
            DanmakuLayout.laneCountFor(
                videoHeightPx = dh,
                laneHeightPx = metrics.laneHeightPx,
                areaRatio = style.areaRatio,
                topMarginPx = effectiveTopMargin,
            )
        } else {
            metrics.laneCount
        }
    }
    val emoteAspects = remember(emoteBitmaps) { EmoteImages.aspectsOfBitmaps(emoteBitmaps) }
    val textMeasurer = rememberTextMeasurer()
    val layoutCache = remember(textMeasurer, fontSp, density) {
        LiveTextLayoutCache(
            textMeasurer = textMeasurer,
            textStyle = TextStyle(
                color = Color.White,
                fontFamily = DesktopFontFamily,
                fontSize = fontSp,
                fontWeight = FontWeight.Medium,
            ),
        )
    }
    val lineHeightPx = maxOf(layoutCache.lineHeightPx, metrics.fontSizePx)
    val stroke = remember(metrics.outlineWidthPx) {
        Stroke(width = metrics.outlineWidthPx * 2f, join = StrokeJoin.Round)
    }
    val outlineColor = remember { Color.Black.copy(alpha = DanmakuLayout.OUTLINE_ALPHA_FACTOR) }
    val layerPaint = remember { SkiaPaint() }
    DisposableEffect(layerPaint) {
        onDispose { runCatching { layerPaint.close() } }
    }

    Canvas(modifier = modifier) {
        val nowMillis = nowMillisProvider()
        scrollTrack.sync(
            events = events,
            nowMillis = nowMillis,
            viewWidthPx = dw,
            laneCount = effectiveLaneCount,
            textSizePx = metrics.fontSizePx,
            laneHeightPx = metrics.laneHeightPx,
            travelMillis = metrics.travelMillis,
            emoteAspects = emoteAspects,
            sessionPlatform = sessionPlatform,
            measure = { text -> estimateDanmakuTextWidth(text, metrics.fontSizePx) },
        )
        val active = scrollTrack.activeItems(nowMillis)
        if (active.isEmpty()) return@Canvas

        val originTopY = dy + effectiveTopMargin
        var minVisibleY = Float.POSITIVE_INFINITY
        var maxVisibleY = Float.NEGATIVE_INFINITY
        var hasVisible = false
        for (entry in active) {
            if (entry.lane < 0 || entry.lane + entry.laneSpan > effectiveLaneCount) continue
            hasVisible = true
            val topY = originTopY + entry.lane * metrics.laneHeightPx
            val bandHeight = entry.laneSpan * metrics.laneHeightPx
            val bottomY = topY + bandHeight
            val textTopY = topY + DanmakuTrack.centeredOffsetInBand(bandHeight, lineHeightPx)
            val textBottomY = textTopY + lineHeightPx
            if (topY < minVisibleY) minVisibleY = topY
            if (textTopY < minVisibleY) minVisibleY = textTopY
            if (bottomY > maxVisibleY) maxVisibleY = bottomY
            if (textBottomY > maxVisibleY) maxVisibleY = textBottomY
        }
        if (!hasVisible) return@Canvas

        clipRect(
            left = viewportRect.left,
            top = viewportRect.top,
            right = viewportRect.right,
            bottom = viewportRect.bottom,
        ) {
            val useAlphaLayer = metrics.fillAlpha < 0.999f
            val native = drawContext.canvas.nativeCanvas
            val savedLayer = if (useAlphaLayer) {
                val pad = metrics.outlineWidthPx + 4f
                val layerLeft = viewportRect.left.coerceAtLeast(0f)
                val layerRight = viewportRect.right.coerceAtMost(size.width)
                val layerTop = (minVisibleY - pad).coerceAtLeast(viewportRect.top).coerceAtLeast(0f)
                val layerBottom = (maxVisibleY + pad).coerceAtMost(viewportRect.bottom).coerceAtMost(size.height)
                if (layerRight <= layerLeft || layerBottom <= layerTop) return@clipRect
                layerPaint.alpha = (metrics.fillAlpha * 255f).roundToInt().coerceIn(0, 255)
                native.saveLayer(SkiaRect.makeLTRB(layerLeft, layerTop, layerRight, layerBottom), layerPaint)
            } else {
                -1
            }
            try {
                for (entry in active) {
                    if (entry.lane < 0 || entry.lane + entry.laneSpan > effectiveLaneCount) continue
                    val x = scrollTrack.xAt(entry, nowMillis, dx, dw)
                    val y = originTopY + entry.lane * metrics.laneHeightPx
                    val bandHeight = entry.laneSpan * metrics.laneHeightPx
                    val itemColor = Color(DanmakuExport.rgbFor(entry.item.kind) or (0xFF shl 24))
                    val textY = y + DanmakuTrack.centeredOffsetInBand(bandHeight, lineHeightPx)

                    var cursorX = x
                    for (seg in entry.segments) {
                        when (seg) {
                            is Segment.Text -> {
                                if (seg.text.isEmpty()) continue
                                val layout = layoutCache.getOrMeasure(seg.text)
                                drawText(layout, color = outlineColor, topLeft = Offset(cursorX, textY), drawStyle = stroke)
                                drawText(layout, color = itemColor, topLeft = Offset(cursorX, textY))
                                cursorX += layout.size.width.toFloat()
                            }

                            is Segment.Emote -> {
                                val bmp = emoteBitmaps[seg.url]
                                if (bmp != null) {
                                    val emoteTopF = y + DanmakuTrack.centeredOffsetInBand(bandHeight, seg.height)
                                    val w = seg.width.roundToInt().coerceAtLeast(1)
                                    val h = seg.height.roundToInt().coerceAtLeast(1)
                                    val filterQuality = if (bmp.width > w * 2f || bmp.height > h * 2f) {
                                        FilterQuality.Medium
                                    } else {
                                        FilterQuality.High
                                    }
                                    drawImage(
                                        image = bmp,
                                        dstOffset = IntOffset(cursorX.roundToInt(), emoteTopF.roundToInt()),
                                        dstSize = IntSize(w, h),
                                        filterQuality = filterQuality,
                                    )
                                    cursorX += seg.width
                                } else if (seg.fallbackText.isNotEmpty()) {
                                    val fallbackLayout = layoutCache.getOrMeasure(seg.fallbackText)
                                    drawText(fallbackLayout, color = outlineColor, topLeft = Offset(cursorX, textY), drawStyle = stroke)
                                    drawText(fallbackLayout, color = itemColor, topLeft = Offset(cursorX, textY))
                                    cursorX += fallbackLayout.size.width.toFloat()
                                }
                            }
                        }
                    }
                }
            } finally {
                if (useAlphaLayer && savedLayer >= 0) {
                    native.restoreToCount(savedLayer)
                }
            }
        }
    }
}
