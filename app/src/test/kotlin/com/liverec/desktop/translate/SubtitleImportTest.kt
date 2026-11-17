package com.liverec.desktop.translate
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
class SubtitleImportTest {
 @Test fun externalImportWritesOnlyMatchingVideoSubtitle() {
  val dir=Files.createTempDirectory("subtitle-import").toFile()
  try {
   val a=File(dir,"a.mp4").apply {writeText("a")}
   val b=File(dir,"b.mp4").apply {writeText("b")}
   File(dir,"b.srt").writeText("keep")
   SubtitleService.importSrt(dir,"1\n00:00:01,000 --> 00:00:02,000\nImported\n",a)
   assertEquals("Imported",loadFileCues(a).single().source)
   assertEquals("keep",File(dir,"b.srt").readText())
   assertFalse(File(dir,"subtitles.jsonl").exists())
  } finally {dir.deleteRecursively()}
 }
 @Test fun copySidecarFollowsImportedMediaName() {
  val dir=Files.createTempDirectory("subtitle-copy").toFile()
  try {
   val original=File(dir,"source.mp4").apply {writeText("v")}
   File(dir,"source.srt").writeText("1\n00:00:00,000 --> 00:00:01,000\nCopy\n")
   val target=File(dir,"renamed.mp4").apply {writeText("v")}
   copySubtitleSidecar(original,target)
   assertEquals("Copy",loadFileCues(target).single().source)
  } finally {dir.deleteRecursively()}
 }
}
