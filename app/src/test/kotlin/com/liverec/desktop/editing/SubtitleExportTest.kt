package com.liverec.desktop.editing
import com.liverec.desktop.postprocess.GpuEncoder
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class SubtitleExportTest {
 private val plan=ExportPlan.Ready(listOf(ExportSlice(File("input.mp4"),0,2000,0)),emptyList(),2000,1000)
 private val shapes=listOf(SliceShape(320,240,25.0,true,true))
 @Test fun softSubtitleIsAnAdditionalMovTextInput() {
  val args=buildExportArgs(plan,shapes,Canvas(320,240,25.0),GpuEncoder.CPU,File("out.tmp"),subtitleFile=File("caption.srt"),subtitleMode="soft")
  assertTrue(args.contains("mov_text"));assertTrue(args.contains("1:s:0"));assertTrue(args.contains(File("caption.srt").absolutePath))
 }
 @Test fun burnedSubtitleFiltersConcatenatedVideoAndDoesNotAddTextTrack() {
  val args=buildExportArgs(plan,shapes,Canvas(320,240,25.0),GpuEncoder.CPU,File("out.tmp"),subtitleFile=File("caption.srt"),subtitleMode="burn")
  assertTrue(args[args.indexOf("-filter_complex")+1].contains("[vout]subtitles="))
  assertTrue(args.contains("[vsub]"));assertFalse(args.contains("mov_text"))
 }
}
