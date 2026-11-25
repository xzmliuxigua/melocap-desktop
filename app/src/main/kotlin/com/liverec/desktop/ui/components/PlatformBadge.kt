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
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.PlatformBrand

@Composable
fun PlatformBadge(
    platform: PlatformId,
    modifier: Modifier = Modifier,
) {
    val (bgColor, fgColor) = PlatformBrand.badgeColorsOf(platform, AppleColors.isDark)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bgColor)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = platform.displayName,
            color = fgColor,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}
