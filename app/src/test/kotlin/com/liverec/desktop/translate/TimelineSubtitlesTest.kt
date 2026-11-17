package com.liverec.desktop.translate

import com.liverec.desktop.editing.ExportSlice
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class TimelineSubtitlesTest {
 @Test fun actualSlicesMapLocalTimesAcrossRepeatsAndStillImages() {
  val a=File("a.mp4");val still=File("still.png")
  val slices=listOf(ExportSlice(a,1000,2000,0),ExportSlice(still,0,500,1000,true),ExportSlice(a,1000,2000,1500))
  val cues=mapSliceSubtitles(slices) {listOf(SubtitleCue(500,1750,"clip","翻译"))}
  assertEquals(listOf(SubtitleCue(0,750,"clip","翻译"),SubtitleCue(1500,2250,"clip","翻译")),cues)
 }
 @Test fun playlistMapsSurvivingSegmentCuesToContinuousPlayback() {
  val a=File("a.flv");val b=File("b.flv")
  val result=mapPlaylistSubtitles(listOf(a to 1000L,b to 2000L)) { file ->
   if(file==a) listOf(SubtitleCue(300,900,"a")) else listOf(SubtitleCue(100,700,"b"))
  }
  assertEquals(listOf(SubtitleCue(300,900,"a"),SubtitleCue(1100,1700,"b")),result)
 }
}
