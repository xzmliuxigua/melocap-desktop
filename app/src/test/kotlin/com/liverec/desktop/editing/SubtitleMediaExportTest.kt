package com.liverec.desktop.editing

import com.liverec.desktop.translate.*
import com.liverec.desktop.postprocess.FFmpegEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

class SubtitleMediaExportTest {
 private fun command(vararg args: String): String {
  val log=File.createTempFile("subtitle-export-log", ".txt")
  try {
   val process=ProcessBuilder(*args).redirectErrorStream(true).redirectOutput(log).start()
   if(!process.waitFor(40,TimeUnit.SECONDS)) {process.destroyForcibly();fail("FFmpeg timeout")}
   val text=log.readText()
   assertEquals(text.takeLast(3000),0,process.exitValue())
   return text
  } finally {log.delete()}
 }
 @Test fun realMp4ContainsSoftTrackAndBurnedVideoDecodes() = runBlocking {
  val ffmpeg=FFmpegEngine.resolveFfmpegPath()
  assumeTrue(File(ffmpeg).isFile)
  val root=Files.createTempDirectory("subtitle-media-export").toFile()
  try {
   val input=File(root,"input.mp4")
   command(ffmpeg,"-nostdin","-v","error","-f","lavfi","-i","color=c=black:s=320x240:r=25","-f","lavfi","-i","sine=frequency=440:sample_rate=48000","-t","2","-c:v","libx264","-c:a","aac","-pix_fmt","yuv420p",input.absolutePath)
   File(root,"input.srt").writeText(formatSrt(listOf(SubtitleCue(100,1500,"字幕测试 Test"))))
   val plan=ExportPlan.Ready(listOf(ExportSlice(input,0,2000,0)),emptyList(),2000,input.length())
   val soft=File(root,"soft.mp4")
   assertTrue(FilmExporter.export(plan,soft,ffmpeg,"none",subtitleMode="soft") is FilmOutcome.Done)
   val streams=command(FFmpegEngine.resolveFfprobePath(ffmpeg),"-v","error","-show_entries","stream=codec_name,codec_type","-of","json",soft.absolutePath)
   assertTrue(streams.contains("mov_text"))
   assertEquals("字幕测试 Test",parseSrt(File(root,"soft.srt").readText()).single().source)
   val burn=File(root,"burn.mp4")
   assertTrue(FilmExporter.export(plan,burn,ffmpeg,"none",subtitleMode="burn") is FilmOutcome.Done)
   assertFalse("硬压制不得额外写出外挂 .srt 避免双层重影", File(root, "burn.srt").exists())
   command(ffmpeg,"-v","error","-i",burn.absolutePath,"-f","null","-")
   val plainHash=command(ffmpeg,"-v","error","-ss","0.5","-i",input.absolutePath,"-frames:v","1","-f","md5","-")
   val burnHash=command(ffmpeg,"-v","error","-ss","0.5","-i",burn.absolutePath,"-frames:v","1","-f","md5","-")
   assertNotEquals("Burn must change visible pixels",plainHash.trim(),burnHash.trim())
   assertFalse(root.listFiles()!!.any {it.name.endsWith(".tmp") || it.name.endsWith(".filters.txt")})
  } finally {root.deleteRecursively()}
 }
}
