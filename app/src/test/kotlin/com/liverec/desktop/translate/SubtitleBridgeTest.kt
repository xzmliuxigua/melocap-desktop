package com.liverec.desktop.translate

import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Real child JVM, independent of a translator checkout or Python installation. */
object SubtitleProcessFixture {
    @JvmStatic fun main(args: Array<String>) {
        val file=File(args[0]);val mode=args[1]
        if(mode=="wait") {Thread.sleep(60000);return}
        fun event(n: Int,kind: String)=JSONObject().put("protocol",1).put("version","v1").put("request_id","r").put("seq",n).put("kind",kind)
        val hello=event(1,"hello").put("product","live-translator").put("build_id","b").put("command","recognize")
        val cue=event(3,"cue").put("s",100).put("e",900).put("x","中文跨块").put("y","译文")
        file.outputStream().use { out ->
            fun emit(e: JSONObject) {out.write((e.toString()+"\n").toByteArray(Charsets.UTF_8));out.flush()}
            emit(hello)
            if(mode=="backlog") {
                for(i in 2..801) emit(event(i,"progress").put("fraction",0.5).put("stage","backlog"))
                Thread.sleep(60000)
                return
            }
            emit(event(2,"progress").put("fraction",0.5).put("stage","识别中"))
            val bytes=(cue.toString()+"\n").toByteArray(Charsets.UTF_8)
            if(mode=="partial") {for(b in bytes) {out.write(b.toInt());out.flush();Thread.sleep(1)}} else out.write(bytes)
            out.flush()
            if(mode=="truncated") {out.write("{".toByteArray());return}
            if(mode!="missing") emit(event(4,"done").put("count",1).put("duration_ms",1000).put("no_speech",false))
        }
    }
    suspend fun run(mode: String, timeout: Long=5000, progress: (String,Float)->Unit = {_,_->}): SubtitleResult {
        val dir=Files.createTempDirectory("subtitle-process").toFile()
        try {
            val events=File(dir,"events.jsonl").apply {createNewFile()}
            val classpath=System.getProperty("java.class.path").split(File.pathSeparator).joinToString(File.pathSeparator) {File(it).absolutePath}
            val cmd=listOf(File(System.getProperty("java.home"),"bin/java.exe").path,"-cp",classpath,SubtitleProcessFixture::class.java.name,events.path,mode)
            return SubtitleBridge.runProcess(cmd,events,File(dir,"cancel"),timeout,SubtitleCliProtocol("r","b","recognize",progress))
        } finally {dir.deleteRecursively()}
    }
}
class SubtitleBridgeTest {
    @Test fun busyEventStreamStillHonorsTimeout() = runBlocking {
        val start=System.nanoTime()
        var updates=0
        val failure=runCatching {
            SubtitleProcessFixture.run("backlog",timeout=1500) {_,_->updates++;Thread.sleep(10)}
        }.exceptionOrNull()
        val elapsed=(System.nanoTime()-start)/1000000
        assertTrue("Must exercise a live event stream",updates>0)
        assertNotNull(failure)
        assertFalse(failure is CancellationException)
        assertTrue("Timeout took $elapsed ms",elapsed<4000)
    }

    @Test fun timeoutIsReportedAsFailureNotUserCancellation() = runBlocking {
        val failure=runCatching { SubtitleProcessFixture.run("wait",timeout=100) }.exceptionOrNull()
        assertNotNull(failure)
        assertFalse(failure is CancellationException)
    }

    @Test fun readsFinalCuesAndProgress() = runBlocking {
        val updates=mutableListOf<Float>()
        val result=SubtitleProcessFixture.run("normal") {_,f->updates+=f}
        assertEquals("中文跨块",result.cues.single().source);assertTrue(0.5f in updates)
    }
    @Test fun exitZeroWithoutCompletionFails() = runBlocking {
        assertTrue(runCatching {SubtitleProcessFixture.run("missing")}.isFailure)
    }
    @Test fun truncatedEventFails() = runBlocking {
        assertTrue(runCatching {SubtitleProcessFixture.run("truncated")}.isFailure)
    }
    @Test fun cancellationStopsProcessPromptly() = runBlocking {
        val start=System.nanoTime()
        val job=launch(Dispatchers.IO) {SubtitleProcessFixture.run("wait")}
        delay(300);job.cancelAndJoin()
        assertTrue((System.nanoTime()-start)/1000000<5000)
    }
}
