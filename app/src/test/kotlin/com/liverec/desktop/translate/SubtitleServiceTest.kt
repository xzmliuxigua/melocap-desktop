package com.liverec.desktop.translate
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.io.File
class SubtitleServiceTest {
 @Test fun immediatelyFailedWorkerCannotBeOverwrittenByQueuedState() = runBlocking {
  val dir=Files.createTempDirectory("subtitle-immediate-failure").toFile()
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
  val queue=SubtitleTaskQueue(scope) {_,_,_->error("immediate failure")}
  try {
   val video=File(dir,"a.mp4").apply {writeText("fixture")}
   assertTrue(queue.submit(dir,listOf(video to 0L),SubtitleOptions()))
   queue.awaitIdle(dir)
   assertEquals("失败",queue.jobs.value[dir.canonicalPath]!!.phase)
   assertFalse(queue.jobs.value[dir.canonicalPath]!!.busy)
  } finally {scope.cancel();dir.deleteRecursively()}
 }

 @Test fun duplicateTargetRejectedAndFailurePreservesPriorSubtitles() = runBlocking {
  val dir=Files.createTempDirectory("subtitle-job").toFile()
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
  val entered=CompletableDeferred<Unit>(); val release=CompletableDeferred<Unit>()
  val service=SubtitleTaskQueue(scope) { _,_,_ -> entered.complete(Unit);release.await();error("decode failure") }
  try {
   SubtitleStore.replace(dir,listOf(SubtitleCue(0,1000,"previous")))
   val video=File(dir,"a.mp4").apply { writeText("stub") }
   assertTrue(service.submit(dir,listOf(video to 0L),SubtitleOptions()))
   entered.await()
   assertFalse(service.submit(dir,listOf(video to 0L),SubtitleOptions()))
   assertTrue(service.isBusy(dir))
   release.complete(Unit);withTimeout(5000) { service.awaitIdle(dir) }
   assertEquals("previous",loadCuesFor(null,dir).single().source)
   assertEquals("失败",service.jobs.value[dir.canonicalPath]?.phase)
  } finally {scope.cancel();dir.deleteRecursively()}
 }
 @Test fun laterSegmentPublishesSrtAndSessionBarrierIsIndependent() = runBlocking {
  val dir=Files.createTempDirectory("subtitle-auto").toFile()
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
  val service=SubtitleTaskQueue(scope) { _,_,_ -> SubtitleResult(listOf(SubtitleCue(100,900,"new"))) }
  try {
   val video=File(dir,"seg.flv").apply {writeText("stub")}
   assertTrue(service.appendSegment(dir,video,5000,SubtitleOptions()))
   withTimeout(5000) {service.awaitIdle(dir)}
   assertEquals(5100L,loadCuesFor(null,dir).single().startMillis)
   assertTrue(File(dir,"session.srt").readText().contains("00:00:05,100"))
  } finally {scope.cancel();dir.deleteRecursively()}
 }

 @Test fun finalStateReleasesBusyAndExternalGenerationDoesNotPolluteDirectory() = runBlocking {
  val dir=Files.createTempDirectory("subtitle-external-job").toFile()
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
  val service=SubtitleTaskQueue(scope) { _,_,_ -> SubtitleResult(listOf(SubtitleCue(0,1000,"external"))) }
  try {
   val video=File(dir,"standalone.mp4").apply {writeText("stub")}
   service.submit(dir,listOf(video to 0L),SubtitleOptions())
   withTimeout(5000) { service.awaitIdle(dir) }
   assertFalse(service.jobs.value[dir.canonicalPath]!!.busy)
   assertFalse(File(dir,"subtitles.jsonl").exists())
   assertEquals("external",loadFileCues(video).single().source)
  } finally {scope.cancel();dir.deleteRecursively()}
 }
}
