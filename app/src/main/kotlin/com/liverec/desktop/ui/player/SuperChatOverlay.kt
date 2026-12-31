package com.liverec.desktop.ui.player
import com.liverec.desktop.danmaku.tierColorsFor

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import com.liverec.desktop.danmaku.DanmakuItem
import com.liverec.desktop.danmaku.DanmakuKind
import com.liverec.desktop.danmaku.DanmakuLayout
import com.liverec.desktop.danmaku.EmoteImages
import com.liverec.desktop.danmaku.SuperChatLogic
import com.liverec.desktop.danmaku.SuperChatMetrics
import com.liverec.desktop.data.DanmakuStyleConfig
import com.liverec.desktop.player.PlaybackMirrorMode
import com.liverec.desktop.player.PlaybackResizeMode
import com.liverec.desktop.player.PlaybackRotation
import com.liverec.desktop.player.PlaybackZoomLevel
import com.liverec.desktop.ui.i18n.tr
import com.liverec.desktop.ui.theme.DesktopFontFamily
import com.liverec.desktop.ui.theme.TabularNumberStyle
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

internal data class SuperChatOverlayInsets(
    val start: Float,
    val bottom: Float,
)

internal fun superChatOverlayInsets(
    view: Rect,
    boxHeight: Float,
    fontScale: Float = DanmakuStyleConfig.DEFAULT_FONT_SCALE,
): SuperChatOverlayInsets {
    val metrics = DanmakuLayout.superChatMetricsFor(view.width, view.height, fontScale)
    return SuperChatOverlayInsets(
        start = view.left + metrics.xLeft,
        bottom = (boxHeight - view.bottom) + metrics.bottomMargin,
    )
}

internal fun superChatOverlayCardWidth(
    view: Rect,
    fontScale: Float = DanmakuStyleConfig.DEFAULT_FONT_SCALE,
): Float = DanmakuLayout.superChatMetricsFor(view.width, view.height, fontScale).cardWidth

internal fun samplePreviewSuperChats(sampleUser: String, sampleText: String): List<DanmakuItem> = listOf(
    DanmakuItem(
        atMillis = 0L,
        text = sampleText,
        user = sampleUser,
        uid = 0L,
        kind = DanmakuKind.SUPER_CHAT,
        price = 50,
        holdMillis = SuperChatLogic.DEFAULT_HOLD_MILLIS,
    ),
)

/**
 * 醒目留言（Super Chat）分层悬浮卡片（1:1 还原 B 站网页版展开卡片，支持自定义位置与上下半屏自动堆叠）。
 *
 * 严格限定在实际视频内容矩形 `(dx, dy, dw, dh)` 内渲染，所有尺寸、位置、圆角、内边距与字号均复用
 * [DanmakuLayout.superChatMetricsFor]，并通过离屏单次合成应用 [DanmakuStyleConfig.opacity]，
 * 与 `DanmakuOverlayRenderer` 和 `DanmakuExport` 硬压制保持 1:1 一致。
 */
@Composable
fun SuperChatOverlay(
    items: List<DanmakuItem>,
    videoWidth: Int,
    videoHeight: Int,
    positionMillis: Long,
    resizeMode: PlaybackResizeMode = PlaybackResizeMode.FIT,
    rotation: PlaybackRotation = PlaybackRotation.ROTATION_0,
    zoom: PlaybackZoomLevel = PlaybackZoomLevel.ZOOM_100,
    extraBottomInsetPx: Float = 0f,
    style: DanmakuStyleConfig = DanmakuStyleConfig(),
    modifier: Modifier = Modifier,
    mirror: PlaybackMirrorMode = PlaybackMirrorMode.NORMAL,
    showSampleWhenEmpty: Boolean = false,
) {
    val safeStyle = remember(style) { style.sanitized() }
    if (!safeStyle.showSuperChat && !showSampleWhenEmpty) return

    val scItems = remember(items) {
        items.filter { it.kind == DanmakuKind.SUPER_CHAT && it.text.isNotBlank() }
    }
    val realActiveSCs = remember(scItems, positionMillis / 250L) {
        SuperChatLogic.activeSuperChats(scItems, positionMillis, maxCount = 3)
    }
    val sampleUser = tr("示例观众")
    val sampleText = tr("拖动即可调整醒目留言 SC 显示位置")
    val activeSCs = if (realActiveSCs.isNotEmpty()) {
        realActiveSCs
    } else if (showSampleWhenEmpty) {
        remember(sampleUser, sampleText) { samplePreviewSuperChats(sampleUser, sampleText) }
    } else {
        emptyList()
    }
    if (activeSCs.isEmpty()) return

    BoxWithConstraints(modifier) {
        if (!constraints.hasBoundedWidth || !constraints.hasBoundedHeight) return@BoxWithConstraints
        val density = LocalDensity.current
        val boxWidth = constraints.maxWidth.toFloat()
        val boxHeight = constraints.maxHeight.toFloat()

        val view = computeDanmakuViewportRect(
            containerWidthPx = boxWidth,
            containerHeightPx = boxHeight,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            resizeMode = resizeMode,
            rotation = rotation,
            zoom = zoom,
            mirror = mirror,
        )
        // 布局只接受整数像素；向内取整，避免分数缩放时卡片越过真实画幅边缘。
        val left = ceil(view.left).toInt()
        val top = ceil(view.top).toInt()
        val right = floor(view.right).toInt()
        val bottom = floor(view.bottom).toInt()
        if (right <= left || bottom <= top) return@BoxWithConstraints

        val innerW = (right - left).coerceAtLeast(1)
        val innerH = (bottom - top).coerceAtLeast(1)
        val metrics = remember(innerW, innerH, safeStyle) {
            DanmakuLayout.superChatMetricsFor(
                videoWidthPx = innerW.toFloat(),
                videoHeightPx = innerH.toFloat(),
                style = safeStyle,
            )
        }
        val extraInsideView = (extraBottomInsetPx - (boxHeight - bottom)).coerceAtLeast(0f)
        val bottomInsideView = maxOf(metrics.bottomMargin, extraInsideView)
        val cardWidthPx = metrics.cardWidth.roundToInt().coerceAtLeast(1)
        val maxOffsetX = (innerW - cardWidthPx).coerceAtLeast(0)
        val offsetX = metrics.xLeft.roundToInt().coerceIn(0, maxOffsetX)
        var stackHeightPx by remember { mutableIntStateOf(0) }

        Box(
            modifier = Modifier
                .absoluteOffset { IntOffset(left, top) }
                .size(
                    width = with(density) { innerW.toDp() },
                    height = with(density) { innerH.toDp() },
                )
                .clipToBounds(),
        ) {
            val maxStackOffsetY = (innerH - stackHeightPx).coerceAtLeast(0)
            val stackModifier = if (metrics.stackDownwards) {
                val offsetY = metrics.topMargin.roundToInt().coerceIn(0, maxStackOffsetY)
                Modifier
                    .align(Alignment.TopStart)
                    .onSizeChanged { stackHeightPx = it.height }
                    .offset { IntOffset(offsetX, offsetY) }
            } else {
                val bottomOffset = bottomInsideView.roundToInt().coerceIn(0, maxStackOffsetY)
                Modifier
                    .align(Alignment.BottomStart)
                    .onSizeChanged { stackHeightPx = it.height }
                    .offset { IntOffset(offsetX, -bottomOffset) }
            }
            WebSuperChatStack(
                activeSCs = activeSCs,
                metrics = metrics,
                opacity = safeStyle.opacity,
                modifier = stackModifier,
            )
        }
    }
}

/**
 * 可复用的 B 站网页版左下角展开 SC 卡片栈（播放器叠层与剪辑预览共用）。
 *
 * 自动按 `userFaceUrl` 异步缓存加载圆形头像；无 URL 或加载失败时显示同色调首字圆形占位头像。
 */
@Composable
internal fun WebSuperChatStack(
    activeSCs: List<DanmakuItem>,
    metrics: SuperChatMetrics,
    opacity: Float,
    modifier: Modifier = Modifier,
) {
    if (activeSCs.isEmpty()) return
    val density = LocalDensity.current
    val faceUrls = remember(activeSCs) { EmoteImages.avatarUrlsOf(activeSCs) }
    val activeUrlSet = remember(faceUrls) { faceUrls.toSet() }
    var avatarBitmaps by remember {
        mutableStateOf(
            faceUrls.mapNotNull { url -> EmoteImages.cachedAvatarBitmap(url)?.let { url to it } }
                .toMap().filterKeys { it in activeUrlSet },
        )
    }

    LaunchedEffect(faceUrls) {
        // 只保留当前卡片的头像引用，避免已退场头像绕过独立 LRU 的淘汰。
        avatarBitmaps = avatarBitmaps.filterKeys { it in activeUrlSet }
        if (faceUrls.isEmpty()) {
            avatarBitmaps = emptyMap()
            return@LaunchedEffect
        }
        val memoryHits = faceUrls.mapNotNull { url ->
            EmoteImages.cachedAvatarBitmap(url)?.let { url to it }
        }.toMap()
        if (memoryHits.isNotEmpty()) {
            avatarBitmaps = (avatarBitmaps + memoryHits).filterKeys { it in activeUrlSet }
        }
        val missing = faceUrls.filterNot { it in memoryHits }
        if (missing.isNotEmpty()) {
            EmoteImages.preloadProgressiveAvatars(missing) { snapshot ->
                if (snapshot.isNotEmpty()) {
                    avatarBitmaps = (avatarBitmaps + snapshot).filterKeys { it in activeUrlSet }
                }
            }
        }
    }

    val cardWidthPx = metrics.cardWidth.roundToInt().coerceAtLeast(1)
    Column(
        modifier = modifier.width(with(density) { cardWidthPx.toDp() }),
        verticalArrangement = Arrangement.spacedBy(with(density) { metrics.cardGap.toDp() }),
    ) {
        // 向上堆叠时最新卡片排最后贴底；向下堆叠时最新卡片排最前贴顶，与 ASS / Skia 完全一致。
        val ordered = if (metrics.stackDownwards) activeSCs.asReversed() else activeSCs
        ordered.forEach { sc ->
            val normalizedFace = remember(sc.userFaceUrl) {
                sc.userFaceUrl?.let(EmoteImages::normalizeAvatarUrl)
            }
            val avatarBitmap = normalizedFace?.let {
                avatarBitmaps[it] ?: EmoteImages.cachedAvatarBitmap(it)
            }
            WebSuperChatCard(
                item = sc,
                metrics = metrics,
                opacity = opacity,
                avatarBitmap = avatarBitmap,
            )
        }
    }
}

@Composable
private fun WebSuperChatCard(
    item: DanmakuItem,
    metrics: SuperChatMetrics,
    opacity: Float,
    avatarBitmap: ImageBitmap?,
) {
    val density = LocalDensity.current
    val tierColors = remember(item.price) {
        SuperChatLogic.tierColorsFor(item.price)
    }
    val shape = remember(metrics.cornerRadius, density) {
        RoundedCornerShape(with(density) { metrics.cornerRadius.toDp() })
    }
    val borderWidthDp = with(density) { metrics.borderWidth.toDp() }
    val headerHeightDp = with(density) { metrics.headerHeight.toDp() }
    val bodyPadXDp = with(density) { metrics.bodyPadX.toDp() }
    val bodyPadYDp = with(density) { metrics.bodyPadY.toDp() }
    val avatarSizeDp = with(density) { metrics.avatarSize.toDp() }
    val avatarGapDp = with(density) { metrics.avatarGap.toDp() }
    val lineGapDp = with(density) { (1.5f * metrics.scale).toDp() }

    val userFontSizeSp = with(density) { metrics.headerUserFontSizePx.toSp() }
    val userLineHeightSp = with(density) { (metrics.headerUserFontSizePx * 1.22f).toSp() }
    val priceFontSizeSp = with(density) { metrics.headerPriceFontSizePx.toSp() }
    val priceLineHeightSp = with(density) { (metrics.headerPriceFontSizePx * 1.2f).toSp() }
    val bodyFontSizeSp = with(density) { metrics.fontSizePx.toSp() }
    val bodyLineHeightSp = with(density) { metrics.lineHeightPx.toSp() }
    val avatarInitialSp = with(density) { (metrics.avatarSize * 0.48f).toSp() }
    val displayUser = item.user.ifBlank { tr("观众") }

    // 整张卡片通过离屏层统一应用一次 opacity，与 DanmakuOverlayRenderer.saveLayer 完全一致，避免底色、边框与文字叠色透暗
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = opacity
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .clip(shape),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 上半部分：浅色柔和顶栏（左侧圆形头像 + 右侧双行用户名与电池数）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(headerHeightDp)
                    .background(tierColors.headerBg)
                    .padding(horizontal = bodyPadXDp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(avatarGapDp),
            ) {
                Box(
                    modifier = Modifier
                        .size(avatarSizeDp)
                        .clip(CircleShape)
                        .background(tierColors.bodyBg),
                    contentAlignment = Alignment.Center,
                ) {
                    if (avatarBitmap != null) {
                        Image(
                            bitmap = avatarBitmap,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Text(
                            text = SuperChatLogic.avatarInitial(displayUser),
                            fontFamily = DesktopFontFamily,
                            fontSize = avatarInitialSp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            modifier = Modifier.clearAndSetSemantics {},
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(lineGapDp, Alignment.CenterVertically),
                ) {
                    Text(
                        text = displayUser,
                        fontFamily = DesktopFontFamily,
                        fontSize = userFontSizeSp,
                        lineHeight = userLineHeightSp,
                        fontWeight = FontWeight.Medium,
                        color = tierColors.headerUserText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = SuperChatLogic.formatBattery(item.price),
                        style = TabularNumberStyle,
                        fontSize = priceFontSizeSp,
                        lineHeight = priceLineHeightSp,
                        fontWeight = FontWeight.Bold,
                        color = tierColors.headerPriceText,
                        maxLines = 1,
                    )
                }
            }
            // 下半部分：深色实体正文区
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(tierColors.bodyBg)
                    .padding(horizontal = bodyPadXDp, vertical = bodyPadYDp),
            ) {
                Text(
                    text = item.text,
                    fontFamily = DesktopFontFamily,
                    fontSize = bodyFontSizeSp,
                    lineHeight = bodyLineHeightSp,
                    color = tierColors.bodyText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // 同色调圆角实线外框绘于内容之上，保证外框在顶栏与底框交界处连续完整
        Box(
            modifier = Modifier
                .matchParentSize()
                .border(width = borderWidthDp, color = tierColors.borderColor, shape = shape),
        )
    }
}
