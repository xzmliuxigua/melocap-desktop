package com.liverec.desktop.translate
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class QuickSubtitleTest {
 @Test fun quickClipAcrossFilesUsesExactMillisecondsAndContinuousOutput() {
  val slices=quickClipSlices(listOf(File("a.flv") to 1000L,File("b.flv") to 2000L),750,1800)
  assertEquals(2,slices.size)
  assertEquals(750L,slices[0].inMillis);assertEquals(1000L,slices[0].outMillis)
  assertEquals(0L,slices[1].inMillis);assertEquals(800L,slices[1].outMillis);assertEquals(250L,slices[1].atMillis)
 }
}
