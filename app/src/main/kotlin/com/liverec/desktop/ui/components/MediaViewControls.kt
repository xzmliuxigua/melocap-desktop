package com.liverec.desktop.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.ui.screens.MediaLoadState
import com.liverec.desktop.ui.screens.MediaViewMode
import com.liverec.desktop.ui.theme.AppDimens
import com.liverec.desktop.ui.theme.AppleColors
import com.liverec.desktop.ui.theme.TabularNumberStyle

@Composable
internal fun MediaViewSelector(mode: MediaViewMode, onChange: (MediaViewMode) -> Unit) {
    DesktopSegmentedControl(MediaViewMode.entries, mode,
        labelFor = { if (it == MediaViewMode.Grid) "缩略图" else "列表" }, onSelect = onChange, slotWidth = 64.dp)
}

@Composable
internal fun MediaLoadPanel(
    state: MediaLoadState,
    kind: String,
    error: Throwable?,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit,
    onClear: () -> Unit,
) {
    when (state) {
        MediaLoadState.Loading -> DesktopStatePanel(DesktopContentState.Loading, modifier)
        MediaLoadState.Error -> DesktopStatePanel(DesktopContentState.Error("无法读取$kind",
            error?.message?.takeIf { it.isNotBlank() } ?: "请检查媒体目录是否可访问，再重试。"), modifier, onRetry)
        MediaLoadState.NoMatch -> DesktopStatePanel(DesktopContentState.Empty(Icons.Default.SearchOff,
            "没有符合条件的$kind", "更换关键词或清除当前筛选，已有文件不会被删除。"), modifier,
            action = { TextButton(onClick = onClear) { Text("清除筛选") } })
        MediaLoadState.Empty -> DesktopStatePanel(DesktopContentState.Empty(Icons.Default.VideoLibrary,
            if (kind == "录播") "还没有录到任何文件" else "还没有导出作品",
            if (kind == "录播") "去「主播监控」页添加直播间，开启录制。" else "在媒体库切片，或在剪辑专区导出成片后显示在这里。"), modifier)
        MediaLoadState.Ready -> Unit
    }
}

/** Honest placeholder: it never substitutes a stock picture for actual media. */
@Composable
internal fun MediaThumbnailPlaceholder(loading: Boolean, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.background(AppleColors.SurfaceElevated).padding(8.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(18.dp), color = AppleColors.Accent, strokeWidth = 2.dp)
            Text("缩略图生成中", color = AppleColors.LabelSecondary, fontSize = 11.sp, lineHeight = 16.sp)
        } else {
            Icon(Icons.Default.VideoLibrary, null, Modifier.size(20.dp), tint = AppleColors.LabelSecondary)
            Text("缩略图不可用", color = AppleColors.LabelSecondary, fontSize = 11.sp, lineHeight = 16.sp)
            TextButton(onClick = onRetry, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp), modifier = Modifier.height(26.dp)) {
                Text("重试缩略图", fontSize = 11.sp, lineHeight = 16.sp)
            }
        }
    }
}

/** Shared content-list language; file/session ownership stays in each screen's callbacks. */
@Composable
internal fun MediaListItem(
    title: String,
    description: String,
    metadata: String,
    thumbnail: ImageBitmap?,
    thumbnailLoading: Boolean,
    onPlay: () -> Unit,
    onDetail: () -> Unit,
    onRetryThumbnail: () -> Unit,
    modifier: Modifier = Modifier,
    playable: Boolean = true,
    detailLabel: String = "详情",
    onActivate: () -> Unit = onDetail,
) {
    Row(modifier.fillMaxWidth().clip(AppDimens.RadiusCard).background(AppleColors.CardBackground)
        .border(0.8.dp, AppleColors.HairlineBorder, AppDimens.RadiusCard)
        .semantics {
            contentDescription = "$title · $description"
            this[androidx.compose.ui.semantics.SemanticsProperties.Text] = listOf(androidx.compose.ui.text.AnnotatedString("$title · $description"))
        }
        .clickable(role = Role.Button, onClick = onActivate).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(128.dp).height(78.dp).clip(AppDimens.RadiusControl)) {
            if (thumbnail != null) Image(thumbnail, "本文件缩略图", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else MediaThumbnailPlaceholder(thumbnailLoading, onRetryThumbnail, Modifier.fillMaxSize())
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            AppTooltip(title) {
                Text(title, color = AppleColors.LabelPrimary, fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp, lineHeight = 19.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(description, color = AppleColors.LabelSecondary, fontSize = 12.sp, lineHeight = 18.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(metadata, color = AppleColors.LabelSecondary, style = TabularNumberStyle, fontSize = 11.sp, lineHeight = 17.sp)
        }
        AppTooltip("播放该文件") {
            IconButton(onClick = onPlay, enabled = playable, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.PlayArrow, "播放该文件", tint = if (playable) AppleColors.Accent else AppleColors.LabelTertiary)
            }
        }
        DesktopSecondaryButton(onClick = onDetail, contentPadding = PaddingValues(horizontal = 8.dp)) {
            Text(detailLabel, fontSize = 12.sp, lineHeight = 18.sp)
        }
    }
}
