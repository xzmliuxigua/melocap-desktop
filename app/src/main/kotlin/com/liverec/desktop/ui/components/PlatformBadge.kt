package com.liverec.desktop.ui.components
import com.liverec.desktop.platform.localizedShortBadge

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.ui.i18n.LocalAppStrings
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.PlatformBrand

@Composable
fun PlatformBadge(
    platform: PlatformId,
    modifier: Modifier = Modifier,
) {
    val ms = LocalAppStrings.current.monitor
    val isDark = AppleColors.isDark
    val (bgColor, fgColor) = PlatformBrand.badgeColorsOf(platform, isDark)
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(bgColor)
            .border(
                width = if (isDark) 0.6.dp else 0.75.dp,
                color = fgColor.copy(alpha = if (isDark) 0.24f else 0.26f),
                shape = shape,
            )
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = platform.localizedShortBadge(ms),
            color = fgColor,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
