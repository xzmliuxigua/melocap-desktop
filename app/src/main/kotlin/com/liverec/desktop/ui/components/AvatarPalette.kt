package com.liverec.desktop.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import com.liverec.desktop.data.AvatarCache
import com.liverec.desktop.ui.AvatarTones
import com.liverec.desktop.ui.avatarChipOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

@Immutable
data class StreamerAvatarVisual(
    val bitmap: ImageBitmap?,
    val dominantColor: Color,
    val glyph: String,
    val cacheKey: String = "",
)

/**
 * 从 ARGB 像素数组中提取适合通票卡片融合的头像主色调：
 * - 过滤掉纯白底/近黑底与半透明像素（确保白底卡通头像也能抽出衣服/发色）
 * - 按 12 个 30° 色相桶加权统计，高饱和主体色权重更高，避免多色混成灰泥
 * - 输出柔和耐看的 HSV 范围（s ∈ [0.28, 0.78], v ∈ [0.42, 0.85]）
 */
fun extractDominantAvatarColor(
    pixels: IntArray,
    fallback: Color,
): Color {
    if (pixels.isEmpty()) return fallback

    val bucketCount = 12
    val weightSum = FloatArray(bucketCount)
    val rSum = FloatArray(bucketCount)
    val gSum = FloatArray(bucketCount)
    val bSum = FloatArray(bucketCount)
    val hsb = FloatArray(3)

    val step = maxOf(1, pixels.size / 600)
    var validCount = 0

    var i = 0
    while (i < pixels.size) {
        val argb = pixels[i]
        i += step
        val alpha = (argb ushr 24) and 0xFF
        if (alpha < 128) continue

        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF

        java.awt.Color.RGBtoHSB(r, g, b, hsb)
        val hue = hsb[0]
        val sat = hsb[1]
        val bri = hsb[2]

        // 过滤近白背景与极暗底色
        if (bri > 0.92f && sat < 0.14f) continue
        if (bri < 0.10f) continue

        val bucket = ((hue * bucketCount).toInt()).coerceIn(0, bucketCount - 1)
        val weight = 0.25f + sat * sat * 2.2f
        weightSum[bucket] += weight
        rSum[bucket] += (r / 255f) * weight
        gSum[bucket] += (g / 255f) * weight
        bSum[bucket] += (b / 255f) * weight
        validCount++
    }

    if (validCount < 4) return fallback

    var bestBucket = -1
    var bestWeight = 0f
    for (idx in 0 until bucketCount) {
        if (weightSum[idx] > bestWeight) {
            bestWeight = weightSum[idx]
            bestBucket = idx
        }
    }
    if (bestBucket < 0 || bestWeight <= 0f) return fallback

    val avgR = (rSum[bestBucket] / bestWeight).coerceIn(0f, 1f)
    val avgG = (gSum[bestBucket] / bestWeight).coerceIn(0f, 1f)
    val avgB = (bSum[bestBucket] / bestWeight).coerceIn(0f, 1f)

    java.awt.Color.RGBtoHSB(
        (avgR * 255f + 0.5f).toInt().coerceIn(0, 255),
        (avgG * 255f + 0.5f).toInt().coerceIn(0, 255),
        (avgB * 255f + 0.5f).toInt().coerceIn(0, 255),
        hsb,
    )
    val clampedSat = hsb[1].coerceIn(0.28f, 0.78f)
    val clampedBri = hsb[2].coerceIn(0.42f, 0.85f)
    val packed = java.awt.Color.HSBtoRGB(hsb[0], clampedSat, clampedBri)
    return Color(packed or (0xFF shl 24))
}

object AvatarPaletteCache {
    private val cache = ConcurrentHashMap<String, Color>()

    fun peek(cacheKey: String): Color? = cache[cacheKey]

    fun dominantColorOf(
        cacheKey: String,
        bitmap: ImageBitmap,
        fallback: Color,
    ): Color {
        cache[cacheKey]?.let { return it }
        val extracted = runCatching {
            val w = bitmap.width
            val h = bitmap.height
            if (w <= 0 || h <= 0) return@runCatching fallback
            val sampleW = minOf(w, 320)
            val sampleH = minOf(h, 320)
            val startX = ((w - sampleW) / 2).coerceAtLeast(0)
            val startY = ((h - sampleH) / 2).coerceAtLeast(0)
            val pixels = IntArray(sampleW * sampleH)
            bitmap.readPixels(
                buffer = pixels,
                startX = startX,
                startY = startY,
                width = sampleW,
                height = sampleH,
                bufferOffset = 0,
                stride = sampleW,
            )
            extractDominantAvatarColor(pixels, fallback)
        }.getOrDefault(fallback)
        cache[cacheKey] = extracted
        return extracted
    }
}

@Composable
fun rememberStreamerAvatarVisual(
    name: String,
    platformKey: String? = null,
    roomId: String? = null,
    avatarUrl: String? = null,
    allowDiskLookup: Boolean = true,
): StreamerAvatarVisual {
    val chip = remember(name) { avatarChipOf(name) }
    val fallback = AvatarTones[chip.toneIndex]
    val sessionKey = remember(platformKey, roomId) {
        if (!platformKey.isNullOrBlank() && !roomId.isNullOrBlank()) "$platformKey:$roomId" else null
    }
    val effectiveUrl = avatarUrl?.takeIf { it.isNotBlank() }
    val revisionPair by remember(sessionKey) {
        if (sessionKey == null) {
            flowOf(null to 0)
        } else {
            AvatarCache.revisions
                .map { revisions -> sessionKey to (revisions[sessionKey] ?: 0) }
                .distinctUntilChanged()
        }
    }.collectAsState(initial = sessionKey to (sessionKey?.let { AvatarCache.revisions.value[it] ?: 0 } ?: 0))
    // 切换 sessionKey 首帧校验 key，避免残留上一个主播的 revision 污染 paletteKey。
    val revision = when {
        sessionKey == null -> 0
        revisionPair.first == sessionKey -> revisionPair.second
        else -> AvatarCache.revisions.value[sessionKey] ?: 0
    }
    val paletteKey = remember(sessionKey, revision) {
        if (sessionKey != null) "$sessionKey#$revision" else ""
    }

    var bitmap by remember(sessionKey, allowDiskLookup) {
        mutableStateOf(
            if (allowDiskLookup || !effectiveUrl.isNullOrBlank()) {
                sessionKey?.let(AvatarCache::cachedSync)
            } else {
                null
            },
        )
    }
    var dominantColor by remember(sessionKey, allowDiskLookup, fallback) {
        mutableStateOf(
            if ((allowDiskLookup || !effectiveUrl.isNullOrBlank()) && paletteKey.isNotEmpty()) {
                AvatarPaletteCache.peek(paletteKey) ?: fallback
            } else {
                fallback
            },
        )
    }

    LaunchedEffect(sessionKey, allowDiskLookup, revision) {
        if (sessionKey == null) return@LaunchedEffect
        if (!allowDiskLookup && effectiveUrl.isNullOrBlank()) return@LaunchedEffect
        val loaded = AvatarCache.cachedSync(sessionKey)
            ?: if (allowDiskLookup) AvatarCache.loadCachedOrDisk(sessionKey) else null
        if (loaded != null) {
            bitmap = loaded
            val color = withContext(Dispatchers.Default) {
                AvatarPaletteCache.dominantColorOf(paletteKey, loaded, fallback)
            }
            dominantColor = color
        }
    }

    LaunchedEffect(sessionKey, effectiveUrl, allowDiskLookup) {
        if (sessionKey == null || effectiveUrl.isNullOrBlank()) return@LaunchedEffect
        val local = AvatarCache.cachedSync(sessionKey)
            ?: if (allowDiskLookup) AvatarCache.loadCachedOrDisk(sessionKey) else null
        if (local != null) {
            if (bitmap == null) {
                bitmap = local
                val keyNow = "$sessionKey#${AvatarCache.revisionOf(sessionKey)}"
                dominantColor = withContext(Dispatchers.Default) {
                    AvatarPaletteCache.dominantColorOf(keyNow, local, fallback)
                }
            }
            AvatarCache.scheduleRefreshIfStale(sessionKey, effectiveUrl)
        } else {
            val fetched = AvatarCache.getOrFetch(sessionKey, effectiveUrl)
            if (fetched != null) {
                bitmap = fetched
                val keyNow = "$sessionKey#${AvatarCache.revisionOf(sessionKey)}"
                dominantColor = withContext(Dispatchers.Default) {
                    AvatarPaletteCache.dominantColorOf(keyNow, fetched, fallback)
                }
            }
        }
    }

    return StreamerAvatarVisual(
        bitmap = bitmap,
        dominantColor = dominantColor,
        glyph = chip.glyph,
        cacheKey = paletteKey,
    )
}
