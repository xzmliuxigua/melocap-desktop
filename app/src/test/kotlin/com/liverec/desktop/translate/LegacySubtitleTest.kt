package com.liverec.desktop.translate
import com.liverec.desktop.data.*
import com.liverec.desktop.platform.PlatformId
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
class LegacySubtitleTest {
 @Test fun oldSessionWithoutIndexUsesAllSegmentDurationsBeforeClipping() {
  val dir=Files.createTempDirectory("subtitle-old").toFile()
  try {
   SessionMetaStore.write(dir,SessionMeta(PlatformId.BILIBILI,"1",1))
   val a=File(dir,"seg_000.flv").apply {writeText("a")}
   val b=File(dir,"seg_001.flv").apply {writeText("b")}
   SubtitleStore.replace(dir,listOf(SubtitleCue(200,800,"first"),SubtitleCue(1200,1800,"second")))
   assertEquals(listOf(SubtitleCue(200,800,"first")),loadFileCues(a) {1000L})
   assertEquals(listOf(SubtitleCue(200,800,"second")),loadFileCues(b) {1000L})
  } finally {dir.deleteRecursively()}
 }
 @Test fun sameNameClipInSessionDirectoryKeepsOwnLocalCaptions() {
  val dir=Files.createTempDirectory("subtitle-clip").toFile()
  try {
   SessionMetaStore.write(dir,SessionMeta(PlatformId.BILIBILI,"1",1))
   SubtitleStore.replace(dir,listOf(SubtitleCue(200,800,"session")))
   val clip=File(dir,"clip_001.mp4").apply {writeText("v")}
   File(dir,"clip_001.srt").writeText(formatSrt(listOf(SubtitleCue(0,500,"clip"))))
   assertEquals("clip",loadFileCues(clip).single().source)
  } finally {dir.deleteRecursively()}
 }
}
