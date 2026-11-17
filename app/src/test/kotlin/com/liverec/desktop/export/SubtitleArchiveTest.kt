package com.liverec.desktop.export
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
class SubtitleArchiveTest {
 @Test fun renamedArchiveCarriesMatchingSubtitleWithoutOverwritingCollision() {
  val root=Files.createTempDirectory("subtitle-archive").toFile()
  try {
   val video=File(root,"cut.mp4").apply{writeText("video")}
   File(root,"cut.srt").writeText("captions")
   val dest=File(root,"exports").apply{mkdirs()}
   val first=ExportLibrary.importClip(video,1000000,"sample",dest)!!
   assertEquals("captions",File(dest,first.nameWithoutExtension+".srt").readText())
   assertFalse(File(root,"cut.srt").exists())
   val secondVideo=File(root,"cut.mp4").apply{writeText("video2")}
   File(root,"cut.srt").writeText("captions2")
   val second=ExportLibrary.importClip(secondVideo,1000000,"sample",dest)!!
   assertNotEquals(first,second)
   assertEquals("captions",File(dest,first.nameWithoutExtension+".srt").readText())
   assertEquals("captions2",File(dest,second.nameWithoutExtension+".srt").readText())
  } finally {root.deleteRecursively()}
 }
}
