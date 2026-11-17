package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.ui.theme.PlatformBrand

@Composable
fun PlatformBadge(
    platform: PlatformId,
    modifier: Modifier = Modifier,
) {
    val brandColor = PlatformBrand.colorOf(platform)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(brandColor.copy(alpha = 0.2f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = platform.displayName,
            color = brandColor,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}
