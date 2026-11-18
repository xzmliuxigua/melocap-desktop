package com.liverec.desktop.translate

import com.liverec.desktop.data.MonitorConfig
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class SubtitleJobFileTest {
    private fun settings() = MonitorConfig().effectiveSubtitleSettings(TranslatorInstallation.parseModelSettings(modelCapabilities()))!!
    @Test fun temporaryJobConfigIsRemovedOnSuccessFailureTimeoutAndCancellation() = runBlocking {
        for(mode in listOf("normal","missing","wait","cancel")) {
            var directory: File?=null
            val entered=CompletableDeferred<Unit>()
            val state=TranslatorState(TranslatorStatus.READY,"fixture",version="v1",buildId="b")
            val task=async {
                runCatching {
                    SubtitleBridge.execute(state,"recognize",if(mode=="wait") 100 else 5000,modelSettings=settings()) {events,_,id,job ->
                        directory=events.parentFile
                        assertNotNull(job)
                        assertTrue(job!!.isFile)
                        val json=JSONObject(job.readText(Charsets.UTF_8))
                        assertEquals("sensevoice-small",json.getString("local_asr_model"))
                        assertEquals("ja",json.getString("source_language"))
                        assertFalse(json.has("api_key"));assertFalse(json.has("custom_api_key"))
                        entered.complete(Unit)
                        val classpath=System.getProperty("java.class.path").split(File.pathSeparator).joinToString(File.pathSeparator) {File(it).absolutePath}
                        // The fixture's IDs are constant; replace generated identity in the parser via this command's event transformer.
                        listOf(File(System.getProperty("java.home"),"bin/java.exe").path,"-cp",classpath,JobFileProcessFixture::class.java.name,
                            events.absolutePath,if(mode=="cancel") "wait" else mode,job.absolutePath,id)
                    }
                }
            }
            entered.await()
            if(mode=="cancel") {task.cancelAndJoin()} else {
                val result=task.await()
                assertEquals(mode,result.isSuccess,mode=="normal")
            }
            assertNotNull(directory)
            assertFalse("Temporary job data survived $mode",directory!!.exists())
        }
    }
}

object JobFileProcessFixture {
    @JvmStatic fun main(args: Array<String>) {
        val events=File(args[0]);val mode=args[1]
        val payload=JSONObject(File(args[2]).readText(Charsets.UTF_8))
        check(payload.getString("local_asr_model")=="sensevoice-small")
        if(mode=="wait") {Thread.sleep(60000);return}
        // The bridge passes the task request ID in a side argument.
        val id=args[3]
        fun event(seq: Int,kind: String)=JSONObject().put("protocol",1).put("version","v1").put("request_id",id).put("seq",seq).put("kind",kind)
        events.appendText(event(1,"hello").put("product","live-translator").put("build_id","b").put("command","recognize").toString()+"\n")
        if(mode=="missing") return
        events.appendText(event(2,"done").put("count",0).put("duration_ms",1000).put("no_speech",true).toString()+"\n")
    }
}
