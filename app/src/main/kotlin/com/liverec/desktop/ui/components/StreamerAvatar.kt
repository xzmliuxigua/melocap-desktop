package com.liverec.desktop.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.AvatarCache
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.ui.AvatarTones
import com.liverec.desktop.ui.avatarChipOf
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.PlatformBrand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 主播头像：优先渲染本地缓存的真实头像图片，未就绪或无图片时优雅降级为首字色块。
 *
 * 100% 对齐移动端 `StreamerAvatar.kt`：
 * 接收 [platformKey] 与 [roomId]，自动根据 sessionKey 从 [RoomDirectory] 查询已有的 avatarUrl，
 * 并通过 [AvatarCache] 异步下载与本地持久化缓存。
 *
 * 可选传入 [platform] 展示右下角微型平台小标。
 */
@Composable
fun StreamerAvatar(
    name: String,
    modifier: Modifier = Modifier,
    size: Dp = 38.dp,
    platformKey: String? = null,
    roomId: String? = null,
    avatarUrl: String? = null,
    platform: PlatformId? = null,
) {
    val sessionKey = remember(platformKey, roomId) {
        if (!platformKey.isNullOrBlank() && !roomId.isNullOrBlank()) "$platformKey:$roomId" else null
    }

    val directory by RoomDirectory.entries.collectAsState()
    val effectiveUrl = avatarUrl?.takeIf { it.isNotBlank() }
        ?: sessionKey?.let { directory[it]?.avatarUrl?.takeIf { u -> u.isNotBlank() } }

    var avatarBitmap by remember(sessionKey, effectiveUrl) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(sessionKey, effectiveUrl) {
        if (sessionKey != null && !platformKey.isNullOrBlank() && !roomId.isNullOrBlank()) {
            val url = if (!effectiveUrl.isNullOrBlank()) {
                effectiveUrl
            } else {
                withContext(Dispatchers.IO) {
                    RoomDirectory.resolve(platformKey, roomId)?.avatarUrl
                }
            }
            avatarBitmap = withContext(Dispatchers.IO) {
                AvatarCache.getOrFetch(sessionKey, url)
            }
        }
    }

    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        val img = avatarBitmap
        if (img != null) {
            Image(
                bitmap = img,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .border(1.dp, AppleColors.HairlineBorder, CircleShape),
            )
        } else {
            val chip = avatarChipOf(name)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(AvatarTones[chip.toneIndex]),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = chip.glyph,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = (size.value * 0.44f).sp,
                    maxLines = 1,
                )
            }
        }

        if (platform != null && size >= 32.dp) {
            val badgeSize = (size * 0.42f).coerceAtLeast(16.dp)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 2.dp, y = 2.dp)
                    .size(badgeSize)
                    .clip(CircleShape)
                    .background(PlatformBrand.colorOf(platform))
                    .border(1.5.dp, AppleColors.CardBackground, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = platform.displayName.take(1),
                    color = Color.White,
                    fontSize = (badgeSize.value * 0.56f).sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}
