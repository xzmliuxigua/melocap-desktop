package com.liverec.desktop.editing
import com.liverec.desktop.data.*
import com.liverec.desktop.platform.PlatformId
import com.liverec.desktop.recorder.SegmentSpan
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
class SubtitleSegmentIndexTest {
 @Test fun recordingIndexPreservesOriginalTimeWhenMiddleSegmentIsMissing() {
  val root=Files.createTempDirectory("subtitle-index").toFile()
  try {
   val dir=File(root,"session").apply {mkdirs()}
   File(dir,"seg_000.flv").writeText("stub")
   File(dir,"seg_002.flv").writeText("stub")
   SessionMetaStore.write(dir,SessionMeta(PlatformId.BILIBILI,"1",1,segments=listOf(
    SegmentSpan("seg_000.flv",0,1000),SegmentSpan("seg_001.flv",1000,1000),SegmentSpan("seg_002.flv",2000,1000))))
   val resolver=ClipMaterialResolver(root,File(root,"project")) {"not-an-ffmpeg"}
   val material=resolver.resolve(ClipSource.session("session"))!!
   assertEquals(listOf(0L,2000L),material.parts.map {it.startMillis})
   val plan=planExport(ClipProject("test",listOf(ClipSegment.Video(source=ClipSource.session("session"),range=ClipRange(500,2500))))) {material} as ExportPlan.Ready
   assertEquals(1000L,plan.filmMillis)
   assertEquals(listOf(500L,0L),plan.slices.map {it.inMillis})
  } finally {root.deleteRecursively()}
 }
}
