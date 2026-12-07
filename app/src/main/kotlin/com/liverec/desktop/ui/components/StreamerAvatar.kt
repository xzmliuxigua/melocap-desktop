package com.liverec.desktop.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.data.AvatarCache
import com.liverec.desktop.monitor.RoomDirectory
import com.liverec.desktop.ui.AvatarTones
import com.liverec.desktop.ui.avatarChipOf
import com.liverec.desktop.ui.theme.AppleColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * 主播头像：优先渲染本地缓存的真实头像图片，未就绪或无图片时优雅降级为首字色块。
 *
 * 100% 对齐移动端 `StreamerAvatar.kt`：
 * 接收 [platformKey] 与 [roomId]，自动根据 sessionKey 从 [RoomDirectory] 查询已有的 avatarUrl，
 * 并通过 [AvatarCache] 异步下载与本地持久化缓存。
 *
 */
@Composable
fun StreamerAvatar(
    name: String,
    modifier: Modifier = Modifier,
    size: Dp = 38.dp,
    platformKey: String? = null,
    roomId: String? = null,
    avatarUrl: String? = null,
    shape: Shape = CircleShape,
) {
    val sessionKey = remember(platformKey, roomId) {
        if (!platformKey.isNullOrBlank() && !roomId.isNullOrBlank()) "$platformKey:$roomId" else null
    }

    val explicitUrl = avatarUrl?.takeIf { it.isNotBlank() }
    val directoryUrlPair by remember(sessionKey, explicitUrl) {
        if (explicitUrl != null || sessionKey == null) {
            flowOf(sessionKey to null)
        } else {
            RoomDirectory.entries
                .map { entries -> sessionKey to entries[sessionKey]?.avatarUrl?.takeIf { u -> u.isNotBlank() } }
                .distinctUntilChanged()
        }
    }.collectAsState(
        initial = sessionKey to if (explicitUrl != null || sessionKey == null) {
            null
        } else {
            RoomDirectory.entries.value[sessionKey]?.avatarUrl?.takeIf { u -> u.isNotBlank() }
        },
    )
    // 切换 sessionKey 首帧 collectAsState 尚未切流时，校验 key 并同步回退读取当前条目，杜绝跨主播串图污染缓存。
    val effectiveUrl = explicitUrl ?: when {
        sessionKey == null -> null
        directoryUrlPair.first == sessionKey -> directoryUrlPair.second
        else -> RoomDirectory.entries.value[sessionKey]?.avatarUrl?.takeIf { u -> u.isNotBlank() }
    }

    val revisionPair by remember(sessionKey) {
        if (sessionKey == null) {
            flowOf(null to 0)
        } else {
            AvatarCache.revisions
                .map { revisions -> sessionKey to (revisions[sessionKey] ?: 0) }
                .distinctUntilChanged()
        }
    }.collectAsState(initial = sessionKey to (sessionKey?.let { AvatarCache.revisions.value[it] ?: 0 } ?: 0))
    val revision = when {
        sessionKey == null -> 0
        revisionPair.first == sessionKey -> revisionPair.second
        else -> AvatarCache.revisions.value[sessionKey] ?: 0
    }

    var avatarBitmap by remember(sessionKey) {
        mutableStateOf(sessionKey?.let(AvatarCache::cachedSync))
    }

    LaunchedEffect(sessionKey, revision) {
        if (sessionKey != null) {
            val loaded = AvatarCache.cachedSync(sessionKey)
                ?: AvatarCache.loadCachedOrDisk(sessionKey)
            if (loaded != null) {
                avatarBitmap = loaded
            }
        }
    }

    LaunchedEffect(sessionKey, effectiveUrl) {
        if (sessionKey != null && !platformKey.isNullOrBlank() && !roomId.isNullOrBlank()) {
            val local = AvatarCache.cachedSync(sessionKey)
                ?: AvatarCache.loadCachedOrDisk(sessionKey)
            if (local != null) {
                avatarBitmap = local
            }
            val url = if (!effectiveUrl.isNullOrBlank()) {
                effectiveUrl
            } else {
                withContext(Dispatchers.IO) {
                    RoomDirectory.resolve(platformKey, roomId)?.avatarUrl
                }
            }
            if (!url.isNullOrBlank()) {
                if (local != null) {
                    AvatarCache.scheduleRefreshIfStale(sessionKey, url)
                } else {
                    val fetched = AvatarCache.getOrFetch(sessionKey, url)
                    if (fetched != null) {
                        avatarBitmap = fetched
                    }
                }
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
                    .clip(shape)
                    .border(1.dp, AppleColors.HairlineBorder, shape),
            )
        } else {
            val chip = avatarChipOf(name)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(shape)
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
    }
}
