package com.liverec.desktop.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import org.jetbrains.skia.Paint as SkiaPaint
import org.jetbrains.skia.Rect as SkiaRect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import com.liverec.desktop.core.AppLog
import com.liverec.desktop.danmaku.DanmakuChatLayout
import com.liverec.desktop.danmaku.DanmakuExport
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.danmaku.DanmakuTrack
import com.liverec.desktop.danmaku.EmoteImages
import com.liverec.desktop.danmaku.Segment
import com.liverec.desktop.danmaku.isScrollingDanmaku
import com.liverec.desktop.data.DanmakuDisplayMode
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.player.DanmakuArea
import com.liverec.desktop.player.DanmakuOpacity
import com.liverec.desktop.player.ManagedSkiaFrame
import com.liverec.desktop.player.MediaInfo
import com.liverec.desktop.player.drawManagedSkiaFrame
import com.liverec.desktop.player.PlaybackMirrorMode
import com.liverec.desktop.player.PlaybackNightFilter
import com.liverec.desktop.player.PlaybackResizeMode
import com.liverec.desktop.player.PlaybackRotation
import com.liverec.desktop.player.PlaybackWarmFilter
import com.liverec.desktop.player.PlaybackZoomLevel
import com.liverec.desktop.ui.components.DanmakuChatOverlay
import com.liverec.desktop.ui.theme.DesktopFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 播放画面 + 弹幕叠加层。
 *
 * ## 层次顺序（从下往上）
 *
 * 1. 黑底
 * 2. 视频帧（受镜像/旋转/缩放变换影响）
 * 3. 弹幕（**不受**变换影响）
 * 4. 暗光/暖光滤镜（盖在全部内容上）
 *
 * 弹幕必须放在变换之外：镜像画面时如果弹幕跟着翻，文字会变成反向的鬼画符。
 * 移动端也是这么分层的。
 *
 * ## 弹幕轨道为什么预计算
 *
 * 一场直播动辄几千条弹幕，每帧重排一次轨道 = 每秒 30 次 O(n) 扫描，
 * 会把主线程吃满。所以轨道分配在「弹幕列表 / 画布尺寸 / 字号」变化时才重算一次，
 * 播放过程中只做二分查找取可见窗口。
 */
@Composable
fun PlayerSurface(
    frame: ImageBitmap?,
    media: MediaInfo,
    positionMillis: Long,
    danmaku: List<DanmakuItem>,
    danmakuEnabled: Boolean,
    danmakuOpacity: DanmakuOpacity = DanmakuOpacity.OPACITY_100,
    danmakuArea: DanmakuArea = DanmakuArea.FULL,
    mirror: PlaybackMirrorMode,
    rotation: PlaybackRotation,
    zoom: PlaybackZoomLevel,
    nightFilter: PlaybackNightFilter,
    warmFilter: PlaybackWarmFilter,
    resizeMode: PlaybackResizeMode,
    modifier: Modifier = Modifier,
    /** 弹幕顶部留白（px）。控制栏可见时把弹幕往下压，避免压住标题。 */
    danmakuTopInset: Float = 0f,
    /** 弹幕表情图：url -> 位图。空表时所有弹幕都按纯文字画。 */
    emoteBitmaps: Map<String, ImageBitmap> = emptyMap(),
    /** 聊天流用户头像图：url -> 64px 缩图。空表或缺失时自动回退彩色首字圆形头像。 */
    avatarBitmaps: Map<String, ImageBitmap> = emptyMap(),
    /** 统一弹幕样式配置（非空时完全接管字号、不透明度、区域、速度与常规/SC 开关，与硬压制 1:1 对齐）。 */
    danmakuStyle: DanmakuStyleConfig? = null,
    sessionPlatform: PlatformId? = null,
    /** 可选高频视频帧提供器：提供时仅视频 Canvas 在绘制期读取，避免每帧重组 PlayerSurface/DanmakuLayer。 */
    frameProvider: (() -> ImageBitmap?)? = null,
    /** 可选零双拷贝 Skia 视频帧提供器：优先级高于 [frameProvider]，直绘 nativeCanvas 彻底消除 SkBitmap 拷贝与泄漏。 */
    skiaFrameProvider: (() -> ManagedSkiaFrame?)? = null,
    /** 可选高频播放进度提供器：提供时仅弹幕 Canvas 在绘制期读取，避免逐帧重组。 */
    positionMillisProvider: (() -> Long)? = null,
    /** 聊天流模式下是否将礼物/大航海直接内联显示（避免与独立右下横幅重影）。 */
    giftBannersEnabled: Boolean = true,
    /** 聊天流可视化调整态下，无可见弹幕时展示示例消息方便对齐。 */
    chatShowSampleWhenEmpty: Boolean = false,
    /** 可选视口物理像素尺寸回调（供进程内 libmpv 按窗口自适应输出分辨率）。 */
    onViewportSizeChanged: (Int, Int) -> Unit = { _, _ -> },
) {
    val latestFrame by rememberUpdatedState(frame)
    val latestPositionMillis by rememberUpdatedState(positionMillis)
    val latestOnViewportSizeChanged by rememberUpdatedState(onViewportSizeChanged)
    val fallbackFrameProvider = remember { { latestFrame } }
    val fallbackPositionProvider = remember { { latestPositionMillis } }
    val effectiveFrameProvider: () -> ImageBitmap? = frameProvider ?: fallbackFrameProvider
    val effectivePositionProvider: () -> Long = positionMillisProvider ?: fallbackPositionProvider

    BoxWithConstraints(
        modifier = modifier
            .background(Color.Black)
            .clipToBounds()
            .onSizeChanged { latestOnViewportSizeChanged(it.width, it.height) },
    ) {
        val widthPx = if (constraints.hasBoundedWidth) constraints.maxWidth.toFloat() else 0f
        val heightPx = if (constraints.hasBoundedHeight) constraints.maxHeight.toFloat() else 0f

        // 仅在视频帧真实宽高变化时触发重组；同分辨率逐帧换图不触发 PlayerSurface / DanmakuLayer 重组。
        val sourceDimensions by remember(skiaFrameProvider, effectiveFrameProvider, media.width, media.height) {
            derivedStateOf {
                val activeSkia = skiaFrameProvider?.invoke()
                val activeFrame = if (activeSkia == null) effectiveFrameProvider() else null
                val w = activeSkia?.width?.takeIf { it > 0 }
                    ?: activeFrame?.width?.takeIf { it > 0 }
                    ?: media.width
                val h = activeSkia?.height?.takeIf { it > 0 }
                    ?: activeFrame?.height?.takeIf { it > 0 }
                    ?: media.height
                IntSize(w, h)
            }
        }
        val viewportRect = computeDanmakuViewportRect(
            containerWidthPx = widthPx,
            containerHeightPx = heightPx,
            videoWidth = sourceDimensions.width,
            videoHeight = sourceDimensions.height,
            resizeMode = resizeMode,
            rotation = rotation,
            zoom = zoom,
            mirror = mirror,
        )
        val effectiveStyle = remember(danmakuStyle, danmakuOpacity, danmakuArea) {
            (danmakuStyle ?: DanmakuStyleConfig(
                opacity = danmakuOpacity.alpha,
                areaRatio = danmakuArea.ratio,
            )).sanitized()
        }
        val textMeasurer = rememberTextMeasurer()

        // ---- 视频层（独立叶子 Canvas，仅绘制期读取帧，零重组）----
        VideoFrameCanvas(
            frameProvider = effectiveFrameProvider,
            skiaFrameProvider = skiaFrameProvider,
            mirror = mirror,
            rotation = rotation,
            zoom = zoom,
            resizeMode = resizeMode,
        )

        // ---- 弹幕层（严格裁切并锚定至实际视频内容矩形 (dx, dy, dw, dh)，与烧录 1:1 等比一致）----
        val renderChatStream = effectiveStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM &&
            (danmaku.isNotEmpty() || chatShowSampleWhenEmpty)
        if (danmakuEnabled && viewportRect.width > 0f && viewportRect.height > 0f && (danmaku.isNotEmpty() || renderChatStream)) {
            if (effectiveStyle.displayMode == DanmakuDisplayMode.CHAT_STREAM) {
                val shiftedPositionProvider = remember(effectivePositionProvider, effectiveStyle.offsetMillis) {
                    if (effectiveStyle.offsetMillis == 0L) effectivePositionProvider
                    else ({ effectivePositionProvider() - effectiveStyle.offsetMillis })
                }
                DanmakuChatOverlay(
                    items = danmaku,
                    playheadMsProvider = shiftedPositionProvider,
                    viewportRect = viewportRect,
                    style = effectiveStyle,
                    emoteBitmaps = emoteBitmaps,
                    avatarBitmaps = avatarBitmaps,
                    sessionPlatform = sessionPlatform,
                    includeGifts = giftBannersEnabled,
                    showSampleWhenEmpty = chatShowSampleWhenEmpty,
                )
            } else if (effectiveStyle.showNormal) {
                DanmakuLayer(
                    danmaku = danmaku,
                    positionMillisProvider = effectivePositionProvider,
                    viewportRect = viewportRect,
                    style = effectiveStyle,
                    textMeasurer = textMeasurer,
                    topInsetPx = danmakuTopInset,
                    emoteBitmaps = emoteBitmaps,
                    sessionPlatform = sessionPlatform,
                )
            }
        }

        // ---- 滤镜层 ----
        if (nightFilter.isActive || warmFilter.isActive) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (nightFilter.isActive) {
                    drawRect(color = Color.Black.copy(alpha = nightFilter.dimAlpha))
                }
                if (warmFilter.isActive) {
                    // 琥珀色叠加 + 正片叠底观感：直接盖一层暖色半透明即可，
                    // 真正的色彩矩阵在 Compose Canvas 里没有便宜的实现，视觉差异极小
                    drawRect(color = Color(0xFFFFB74D).copy(alpha = warmFilter.warmAlpha))
                }
            }
        }
    }
}

@Composable
private fun VideoFrameCanvas(
    frameProvider: () -> ImageBitmap?,
    skiaFrameProvider: (() -> ManagedSkiaFrame?)? = null,
    mirror: PlaybackMirrorMode,
    rotation: PlaybackRotation,
    zoom: PlaybackZoomLevel,
    resizeMode: PlaybackResizeMode,
) {
    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = if (mirror == PlaybackMirrorMode.MIRRORED) -zoom.scale else zoom.scale
                scaleY = zoom.scale
                rotationZ = rotation.degrees
            },
    ) {
        val skiaFrame = skiaFrameProvider?.invoke()
        if (skiaFrame != null) {
            if (skiaFrame.width <= 0 || skiaFrame.height <= 0) return@Canvas
            val dest = videoFrameDestination(size.width, size.height, skiaFrame.width, skiaFrame.height, resizeMode)
            if (dest.isEmpty) return@Canvas
            clipRect(0f, 0f, size.width, size.height) {
                drawManagedSkiaFrame(
                    frame = skiaFrame,
                    dstLeft = dest.topLeft.x.toFloat(),
                    dstTop = dest.topLeft.y.toFloat(),
                    dstWidth = dest.size.width.toFloat(),
                    dstHeight = dest.size.height.toFloat(),
                )
            }
            return@Canvas
        }

        val bmp = frameProvider() ?: return@Canvas
        if (bmp.width <= 0 || bmp.height <= 0) return@Canvas

        val dest = videoFrameDestination(size.width, size.height, bmp.width, bmp.height, resizeMode)
        if (dest.isEmpty) return@Canvas

        clipRect(0f, 0f, size.width, size.height) {
            drawImage(image = bmp, dstOffset = dest.topLeft, dstSize = dest.size)
        }
    }
}

private const val SYNC_DANMAKU_TRACK_THRESHOLD = 256
private const val DANMAKU_REBUILD_DEBOUNCE_MS = 150L
private const val MAX_TEXT_LAYOUT_CACHE_ENTRIES = 512

/**
 * 轻量级无分配文本宽度估算器，用于后台 `DanmakuTrack.build` 轨道排布阶段：
 * 彻底避免对 3–10 万条弹幕在主线程或内存中预建海量 `TextLayoutResult`。
 * 略偏保守（约 +3% 余量）保证同轨弹幕绝不追尾重叠，绘制期再对当前可见弹幕按需精确测量。
 */
internal fun estimateDanmakuTextWidth(text: String, fontSizePx: Float): Float {
    if (text.isEmpty() || !fontSizePx.isFinite() || fontSizePx <= 0f) return 0f
    var units = 0f
    var i = 0
    val len = text.length
    while (i < len) {
        val c = text[i]
        val code = c.code
        when {
            Character.isHighSurrogate(c) -> {
                units += 1.20f
                if (i + 1 < len && Character.isLowSurrogate(text[i + 1])) i++
            }
            code == 0x200D || code == 0xFE0E || code == 0xFE0F -> Unit
            // CJK 统一表意/假名/韩文/全角符号及宽幅 BMP 图标符号（★☆♥♦♪—… 等）
            code >= 0x2E80 || code in 0x2010..0x2BFF -> units += 1.05f
            // 宽拉丁字母与宽 ASCII 符号（必须置于通用大小写分支之前，避免低估导致同轨重叠或左侧提前裁切）
            c == 'W' || c == 'M' || c == '@' || c == '%' -> units += 0.98f
            c == 'w' || c == 'm' || c == '#' || c == '&' -> units += 0.86f
            // 窄字符（必须置于 a..z / A..Z 分支之前）
            c == ' ' || c == 'i' || c == 'l' || c == 'I' || c == 'j' || c == 't' || c == 'f' || c == 'r' ||
                c == '.' || c == ',' || c == ':' || c == ';' || c == '!' || c == '|' || c == '\'' || c == '`' -> units += 0.36f
            c in 'A'..'Z' -> units += 0.72f
            c in 'a'..'z' || c in '0'..'9' -> units += 0.60f
            code < 0x80 -> units += 0.58f
            else -> units += 0.85f
        }
        i++
    }
    return units * fontSizePx
}

/** 将弹幕轨道与其配套的几何/字号/排版缓存原子打包，避免异步重建期间旧轨道混用新度量或已过滤弹幕。 */
private class DanmakuRenderSnapshot(
    val source: List<DanmakuItem>,
    val sessionPlatform: PlatformId?,
    val dw: Float,
    val effectiveLaneCount: Int,
    val laneHeightPx: Float,
    val layoutCache: DanmakuTextLayoutCache,
    val lineHeightPx: Float,
    val stroke: Stroke,
    val track: DanmakuTrack,
)

/** 仅缓存当前视口附近可见弹幕的精确文字排版，有界 LRU 防内存膨胀。 */
private class DanmakuTextLayoutCache(
    private val textMeasurer: androidx.compose.ui.text.TextMeasurer,
    private val textStyle: TextStyle,
    private val maxEntries: Int = MAX_TEXT_LAYOUT_CACHE_ENTRIES,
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

/**
 * 弹幕滚动层。
 *
 * 所有几何度量（字号、顶边距、轨道数、描边宽度、滚动时长与透明度）均相对实际视频内容矩形
 * `(dx, dy, dw, dh)` 调用 [DanmakuLayout] 统一公式计算，保证预览所见与 ASS/Skia 硬压制 1:1 一致。
 */
@Composable
private fun DanmakuLayer(
    danmaku: List<DanmakuItem>,
    positionMillisProvider: () -> Long,
    viewportRect: Rect,
    style: DanmakuStyleConfig,
    textMeasurer: androidx.compose.ui.text.TextMeasurer,
    topInsetPx: Float,
    emoteBitmaps: Map<String, ImageBitmap>,
    sessionPlatform: PlatformId?,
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
    val effectiveTopMargin = maxOf(metrics.topMarginPx, topInsetPx.coerceAtLeast(0f))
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

    val layoutCache = remember(textMeasurer, fontSp, density) {
        DanmakuTextLayoutCache(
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

    // 小体量弹幕（<= 256 条）同步走精确 TextMeasurer 测宽，保证像素相位与烧录/排版基线 1:1 对齐；
    // 海量弹幕移交 Dispatchers.Default 异步构建，并在同源窗口缩放或渐进表情加载时做 150ms 防抖合并。
    val syncSnapshot = remember(
        danmaku,
        sessionPlatform,
        effectiveLaneCount,
        dw,
        metrics.fontSizePx,
        metrics.laneHeightPx,
        metrics.travelMillis,
        emoteAspects,
        layoutCache,
        lineHeightPx,
        stroke,
    ) {
        if (danmaku.size > SYNC_DANMAKU_TRACK_THRESHOLD) {
            null
        } else {
            val scrolling = danmaku.filter { it.isScrollingDanmaku(sessionPlatform) }
            val track = DanmakuTrack.build(
                source = scrolling,
                laneCount = effectiveLaneCount,
                viewWidthPx = dw,
                textSizePx = metrics.fontSizePx,
                measure = { text -> layoutCache.getOrMeasure(text).size.width.toFloat() },
                emoteAspects = emoteAspects,
                laneHeightPx = metrics.laneHeightPx,
                travelMillis = metrics.travelMillis,
            )
            DanmakuRenderSnapshot(
                source = danmaku,
                sessionPlatform = sessionPlatform,
                dw = dw,
                effectiveLaneCount = effectiveLaneCount,
                laneHeightPx = metrics.laneHeightPx,
                layoutCache = layoutCache,
                lineHeightPx = lineHeightPx,
                stroke = stroke,
                track = track,
            )
        }
    }

    var asyncSnapshot by remember { mutableStateOf<DanmakuRenderSnapshot?>(null) }
    LaunchedEffect(
        danmaku,
        sessionPlatform,
        effectiveLaneCount,
        dw,
        metrics.fontSizePx,
        metrics.laneHeightPx,
        metrics.travelMillis,
        emoteAspects,
        layoutCache,
        lineHeightPx,
        stroke,
    ) {
        if (danmaku.size <= SYNC_DANMAKU_TRACK_THRESHOLD) {
            asyncSnapshot = null
            return@LaunchedEffect
        }
        val prev = asyncSnapshot
        val sourceChanged = prev == null || prev.source !== danmaku || prev.sessionPlatform != sessionPlatform
        if (sourceChanged) {
            // 切换场次或过滤条件变化时立即清空旧快照并无防抖重建，绝不绘制已被过滤掉的旧弹幕。
            asyncSnapshot = null
        } else {
            // 同源列表因窗口缩放、字号拖动或渐进表情更新触发重排时防抖 150ms。
            delay(DANMAKU_REBUILD_DEBOUNCE_MS)
        }
        val builtTrack = withContext(Dispatchers.Default) {
            val scrolling = danmaku.filter { it.isScrollingDanmaku(sessionPlatform) }
            DanmakuTrack.build(
                source = scrolling,
                laneCount = effectiveLaneCount,
                viewWidthPx = dw,
                textSizePx = metrics.fontSizePx,
                measure = { text -> estimateDanmakuTextWidth(text, metrics.fontSizePx) },
                emoteAspects = emoteAspects,
                laneHeightPx = metrics.laneHeightPx,
                travelMillis = metrics.travelMillis,
            )
        }
        asyncSnapshot = DanmakuRenderSnapshot(
            source = danmaku,
            sessionPlatform = sessionPlatform,
            dw = dw,
            effectiveLaneCount = effectiveLaneCount,
            laneHeightPx = metrics.laneHeightPx,
            layoutCache = layoutCache,
            lineHeightPx = lineHeightPx,
            stroke = stroke,
            track = builtTrack,
        )
    }

    val activeSnapshot = syncSnapshot ?: asyncSnapshot?.takeIf {
        it.source === danmaku && it.sessionPlatform == sessionPlatform
    }

    LaunchedEffect(activeSnapshot?.track) {
        val track = activeSnapshot?.track ?: return@LaunchedEffect
        if (track.emoteStats.itemCount > 0) {
            AppLog.i(
                "PlayerSurface",
                "表情诊断（预览）：${track.emoteStats.report(emoteBitmaps.size)}",
            )
        }
    }

    // 仅在当前帧存在可见弹幕且半透明时，对实际可见轨道紧致矩形申请单次 saveLayer，
    // 无可见弹幕时零 FBO 开销，1/4 屏或半屏弹幕大幅降低离屏像素填充，同时保持与硬压制 1:1 像素一致。
    val safeOffsetMillis = remember(style) { style.sanitized().offsetMillis }
    val layerPaint = remember { SkiaPaint() }
    DisposableEffect(layerPaint) {
        onDispose { runCatching { layerPaint.close() } }
    }
    Canvas(modifier = Modifier.fillMaxSize()) {
        val snap = activeSnapshot ?: return@Canvas
        val track = snap.track
        val nowMillis = positionMillisProvider() - safeOffsetMillis
        val travel = track.travelMillis
        val windowStart = nowMillis - travel
        val originTopY = dy + effectiveTopMargin
        val renderLaneCount = minOf(snap.effectiveLaneCount, effectiveLaneCount)

        var minVisibleY = Float.POSITIVE_INFINITY
        var maxVisibleY = Float.NEGATIVE_INFINITY
        var hasVisible = false
        track.forEachVisible(windowStart, nowMillis) { i ->
            val lane = track.laneAt(i)
            val laneSpan = track.laneSpanAt(i).coerceAtLeast(1)
            if (lane < 0 || lane + laneSpan > renderLaneCount) return@forEachVisible
            hasVisible = true
            val topY = originTopY + lane * snap.laneHeightPx
            val bandHeight = laneSpan * snap.laneHeightPx
            val bottomY = topY + bandHeight
            val textTopY = topY + DanmakuTrack.centeredOffsetInBand(bandHeight, snap.lineHeightPx)
            val textBottomY = textTopY + snap.lineHeightPx
            if (topY < minVisibleY) minVisibleY = topY
            if (textTopY < minVisibleY) minVisibleY = textTopY
            if (bottomY > maxVisibleY) maxVisibleY = bottomY
            if (textBottomY > maxVisibleY) maxVisibleY = textBottomY
            val segCount = track.segmentCountAt(i)
            for (s in 0 until segCount) {
                val seg = track.segmentAt(i, s)
                if (seg is Segment.Emote) {
                    val emoteTop = topY + DanmakuTrack.centeredOffsetInBand(bandHeight, seg.height)
                    val emoteBottom = emoteTop + seg.height
                    if (emoteTop < minVisibleY) minVisibleY = emoteTop
                    if (emoteBottom > maxVisibleY) maxVisibleY = emoteBottom
                }
            }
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
                track.forEachVisible(windowStart, nowMillis) { i ->
                    val lane = track.laneAt(i)
                    val laneSpan = track.laneSpanAt(i).coerceAtLeast(1)
                    if (lane < 0 || lane + laneSpan > renderLaneCount) return@forEachVisible
                    val x = track.xAt(i, nowMillis, dx, snap.dw)
                    val y = originTopY + lane * snap.laneHeightPx
                    val bandHeight = laneSpan * snap.laneHeightPx

                    val itemColor = Color(DanmakuExport.rgbFor(track.items[i].kind) or (0xFF shl 24))
                    val textY = y + DanmakuTrack.centeredOffsetInBand(bandHeight, snap.lineHeightPx)

                    // 绘制期仅对当前可见弹幕按需懒测量并走有界 LRU，同时以真实测宽串联混排文本与表情段。
                    var cursorX = x
                    val segCount = track.segmentCountAt(i)
                    for (s in 0 until segCount) {
                        when (val seg = track.segmentAt(i, s)) {
                            is Segment.Text -> {
                                if (seg.text.isEmpty()) continue
                                val layout = snap.layoutCache.getOrMeasure(seg.text)
                                drawOutlinedDanmakuText(layout, Offset(cursorX, textY), itemColor, outlineColor, snap.stroke)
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
                                    val fallbackLayout = snap.layoutCache.getOrMeasure(seg.fallbackText)
                                    drawOutlinedDanmakuText(fallbackLayout, Offset(cursorX, textY), itemColor, outlineColor, snap.stroke)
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

private fun DrawScope.drawOutlinedDanmakuText(
    layout: TextLayoutResult?,
    topLeft: Offset,
    fillColor: Color,
    outlineColor: Color,
    stroke: Stroke,
) {
    if (layout == null) return
    drawText(layout, color = outlineColor, topLeft = topLeft, drawStyle = stroke)
    drawText(layout, color = fillColor, topLeft = topLeft)
}

internal fun danmakuVisibleBottomY(
    heightPx: Float,
    areaRatio: Float,
    topInsetPx: Float,
    laneHeight: Float,
): Float = (topInsetPx + (heightPx * areaRatio - topInsetPx).coerceAtLeast(laneHeight))
    .coerceAtMost(heightPx)

internal fun isDanmakuLaneVisible(
    lane: Int,
    topInsetPx: Float,
    laneHeight: Float,
    maxBottomY: Float,
    laneSpan: Int = 1,
): Boolean = topInsetPx + (lane + laneSpan.coerceAtLeast(1)) * laneHeight <= maxBottomY + 1f

/** 播放器弹幕视口（实际视频内容矩形）上的全部 1:1 渲染度量快照。 */
internal data class DanmakuViewportMetrics(
    val rect: Rect,
    val fontSizePx: Float,
    val laneHeightPx: Float,
    val topMarginPx: Float,
    val laneCount: Int,
    val outlineWidthPx: Float,
    val travelMillis: Long,
    val fillAlpha: Float,
    val strokeAlpha: Float,
    val emoteAlpha: Float,
)

/**
 * 计算播放器实际视频内容渲染矩形 `(dx, dy, dw, dh)`（严格匹配视频画幅比例、填充模式、旋转与缩放并裁剪至可视画布），
 * 供滚动弹幕与 SC 醒目留言严格限定在真实视频区域内渲染、杜绝越界黑边。
 */
internal fun computeDanmakuViewportRect(
    containerWidthPx: Float,
    containerHeightPx: Float,
    videoWidth: Int,
    videoHeight: Int,
    resizeMode: PlaybackResizeMode = PlaybackResizeMode.FIT,
    rotation: PlaybackRotation = PlaybackRotation.ROTATION_0,
    zoom: PlaybackZoomLevel = PlaybackZoomLevel.ZOOM_100,
    mirror: PlaybackMirrorMode = PlaybackMirrorMode.NORMAL,
): Rect {
    val cw = containerWidthPx
    val ch = containerHeightPx
    if (!cw.isFinite() || !ch.isFinite() || cw <= 0f || ch <= 0f) return Rect.Zero
    val viewport = Rect(0f, 0f, cw, ch)
    if (videoWidth <= 0 || videoHeight <= 0) return viewport

    // 与视频 Canvas 同步：先按未旋转的画布计算目标像素并裁切，再以画布中心缩放、镜像和旋转。
    val dest = videoFrameDestination(cw, ch, videoWidth, videoHeight, resizeMode)
    val local = Rect(dest.left.toFloat(), dest.top.toFloat(), dest.right.toFloat(), dest.bottom.toFloat())
        .intersect(viewport)
    if (local.isEmpty) return Rect.Zero

    val center = viewport.center
    val left = (local.left - center.x) * zoom.scale
    val right = (local.right - center.x) * zoom.scale
    val top = (local.top - center.y) * zoom.scale
    val bottom = (local.bottom - center.y) * zoom.scale
    val x0 = if (mirror == PlaybackMirrorMode.MIRRORED) -right else left
    val x1 = if (mirror == PlaybackMirrorMode.MIRRORED) -left else right
    val transformed = when (rotation) {
        PlaybackRotation.ROTATION_0 -> Rect(x0, top, x1, bottom)
        PlaybackRotation.ROTATION_90 -> Rect(-bottom, x0, -top, x1)
        PlaybackRotation.ROTATION_180 -> Rect(-x1, -bottom, -x0, -top)
        PlaybackRotation.ROTATION_270 -> Rect(top, -x1, bottom, -x0)
    }
    return transformed.translate(center).intersect(viewport)
}

/**
 * 基于真实视频内容矩形 [viewportRect] 与 [style] 计算与硬压制 1:1 等比一致的全部弹幕度量参数。
 */
internal fun computeDanmakuMetrics(
    viewportRect: Rect,
    style: DanmakuStyleConfig,
): DanmakuViewportMetrics {
    val safeStyle = style.sanitized()
    val dh = viewportRect.height.coerceAtLeast(0f)
    val fontSizePx = DanmakuLayout.fontSizeFor(dh, safeStyle.fontScale)
    val laneHeightPx = fontSizePx * DanmakuLayout.LANE_SPACING
    val topMarginPx = DanmakuLayout.topMarginFor(fontSizePx)
    val laneCount = DanmakuLayout.laneCountFor(
        videoHeightPx = dh,
        laneHeightPx = laneHeightPx,
        areaRatio = safeStyle.areaRatio,
        topMarginPx = topMarginPx,
    )
    val outlineWidthPx = DanmakuLayout.outlineWidthFor(fontSizePx)
    val travelMillis = DanmakuLayout.travelMillisFor(safeStyle.speedFactor)
    return DanmakuViewportMetrics(
        rect = viewportRect,
        fontSizePx = fontSizePx,
        laneHeightPx = laneHeightPx,
        topMarginPx = topMarginPx,
        laneCount = laneCount,
        outlineWidthPx = outlineWidthPx,
        travelMillis = travelMillis,
        fillAlpha = safeStyle.opacity,
        strokeAlpha = safeStyle.opacity * DanmakuLayout.OUTLINE_ALPHA_FACTOR,
        emoteAlpha = safeStyle.opacity,
    )
}

/** 按画面比例、旋转与缩放算出视频实际渲染矩形（裁剪到容器可视区），供 SC 与字幕叠加定位复用。 */
internal fun fitVideoRect(
    boxWidth: Float,
    boxHeight: Float,
    videoWidth: Int,
    videoHeight: Int,
    resizeMode: PlaybackResizeMode = PlaybackResizeMode.FIT,
    rotation: PlaybackRotation = PlaybackRotation.ROTATION_0,
    zoom: PlaybackZoomLevel = PlaybackZoomLevel.ZOOM_100,
): Rect = computeDanmakuViewportRect(boxWidth, boxHeight, videoWidth, videoHeight, resizeMode, rotation, zoom)

/** 视频 Canvas 在应用图层变换前实际绘制的整数像素目标矩形。 */
private fun videoFrameDestination(
    boxWidth: Float,
    boxHeight: Float,
    videoWidth: Int,
    videoHeight: Int,
    resizeMode: PlaybackResizeMode,
): IntRect {
    val scale = when (resizeMode) {
        PlaybackResizeMode.FIT -> min(boxWidth / videoWidth, boxHeight / videoHeight)
        PlaybackResizeMode.ZOOM -> max(boxWidth / videoWidth, boxHeight / videoHeight)
        PlaybackResizeMode.FILL -> return IntRect(0, 0, boxWidth.roundToInt(), boxHeight.roundToInt())
    }
    val width = videoWidth * scale
    val height = videoHeight * scale
    val left = ((boxWidth - width) / 2f).roundToInt()
    val top = ((boxHeight - height) / 2f).roundToInt()
    return IntRect(left, top, left + width.roundToInt(), top + height.roundToInt())
}
