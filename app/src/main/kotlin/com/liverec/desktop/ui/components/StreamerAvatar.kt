package com.liverec.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Image
import com.liverec.desktop.ui.theme.AppleColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage
import java.io.File

/**
 * 主播头像：优先渲染本地缓存的真实头像图片，未就绪或无图片时降级为首字色块。
 *
 * 逐字移植自移动端 `ui/StreamerAvatar.kt`，拉图部分换成桌面端现有的
 * [RoomDirectory.avatarUrl] + 直接用 OkHttp 下载到本地缓存目录。
 *
 * 没有头像或加载失败时，使用 [avatarChipOf] 计算稳定的首字与色块。
 */
@Composable
fun StreamerAvatar(
    name: String,
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    avatarFile: File? = null,
) {
    var lastUpdated by remember(avatarFile?.path) { mutableLongStateOf(avatarFile?.lastModified() ?: 0L) }

    val imageBitmap by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = avatarFile?.path,
        key2 = lastUpdated,
    ) {
        value = avatarFile?.let { file ->
            withContext(Dispatchers.IO) {
                runCatching {
                    if (!file.isFile || file.length() <= 0L) null
                    else SkiaImage.makeFromEncoded(file.readBytes()).toComposeImageBitmap()
                }.getOrNull()
            }
        }
    }

    val img = imageBitmap
    if (img != null) {
        Image(
            bitmap = img,
            contentDescription = name,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .border(1.dp, AppleColors.HairlineBorder, CircleShape),
        )
    } else {
        val chip = avatarChipOf(name)
        Box(
            modifier = modifier
                .size(size)
                .background(AvatarTones[chip.toneIndex], CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = chip.glyph,
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                fontSize = (size.value * 0.45f).sp,
                maxLines = 1,
            )
        }
    }
}
