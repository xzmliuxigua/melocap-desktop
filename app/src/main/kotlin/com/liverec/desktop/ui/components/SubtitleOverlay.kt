package com.liverec.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liverec.desktop.translate.SubtitleCue
import com.liverec.desktop.translate.SubtitleTrack
import com.liverec.desktop.ui.theme.DesktopFontFamily

@Composable
fun SubtitleOverlay(cues: List<SubtitleCue>, positionMillis: Long, modifier: Modifier = Modifier, bottomInset: Int = 24) {
    val track=remember(cues) {SubtitleTrack(cues)}
    val cue=track.at(positionMillis) ?: return
    Box(modifier.fillMaxSize().padding(horizontal=18.dp).padding(bottom=bottomInset.dp),contentAlignment=Alignment.BottomCenter) {
        Text(listOf(cue.source,cue.translation).filter {it.isNotBlank()}.joinToString("\n"),
            color=Color.White,fontFamily=DesktopFontFamily,fontSize=19.sp,lineHeight=27.sp,
            textAlign=TextAlign.Center,
            modifier=Modifier.background(Color.Black.copy(alpha=0.7f),RoundedCornerShape(5.dp)).padding(horizontal=12.dp,vertical=5.dp))
    }
}
