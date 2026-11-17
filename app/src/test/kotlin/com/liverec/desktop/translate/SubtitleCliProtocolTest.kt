package com.liverec.desktop.translate

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SubtitleCliProtocolTest {
    private fun event(seq: Int, kind: String) = JSONObject().put("protocol",1).put("version","v1")
        .put("request_id","r").put("seq",seq).put("kind",kind)
    private fun hello() = event(1,"hello").put("product","live-translator").put("build_id","b").put("command","recognize")
    private fun parser() = SubtitleCliProtocol("r","b","recognize")
    @Test fun rejectsConcatenatedAndNonJsonEvents() {
        val invalid=listOf(hello().toString()+"{}", hello().toString()+" garbage",
            hello().toString().replace("\"seq\":1", "\"seq\":01"),
            hello().toString().replace("\"hello\"", "'hello'"),
            hello().toString().dropLast(1)+",}")
        for(line in invalid) assertTrue(line, runCatching {parser().accept(line)}.isFailure)
        val p=parser();p.accept(hello().toString())
        val terminal=event(2,"done").put("count",0).put("duration_ms",0).put("no_speech",true)
        assertTrue(runCatching {p.accept(terminal.toString()+event(3,"error").toString())}.isFailure)
    }
    @Test fun fractionalTimeAndStringSequenceAreRejected() {
        val p=parser();p.accept(hello().toString())
        assertTrue(runCatching {p.accept(event(2,"cue").put("s",0.5).put("e",10).put("x","bad").put("y","").toString())}.isFailure)
        assertTrue(runCatching {parser().accept(hello().put("seq","1").toString())}.isFailure)
    }
    @Test fun acceptsFinalCueAndMatchingCompletion() {
        val p=parser();p.accept(hello().toString())
        p.accept(event(2,"cue").put("s",100).put("e",900).put("x","中文").put("y","译文").toString())
        p.accept(event(3,"done").put("count",1).put("duration_ms",1000).put("no_speech",false).toString())
        assertEquals(listOf(SubtitleCue(100,900,"中文","译文")),p.finish(0).cues)
    }
    @Test fun rejectsForeignRequestAndWrongSequence() {
        for (bad in listOf(hello().put("request_id","other"),hello().put("seq",2))) {
            assertTrue(runCatching {parser().accept(bad.toString())}.isFailure)
        }
    }
    @Test fun rejectsWrongBuildInvalidCueAndMissingDone() {
        assertTrue(runCatching {parser().accept(hello().put("build_id","other").toString())}.isFailure)
        val p=parser();p.accept(hello().toString())
        assertTrue(runCatching {p.accept(event(2,"cue").put("s",-1).put("e",0).toString())}.isFailure)
        assertTrue(runCatching {parser().finish(0)}.isFailure)
    }
    @Test fun rejectsCountMismatchAndRepeatedTerminal() {
        val p=parser();p.accept(hello().toString())
        p.accept(event(2,"done").put("count",2).put("duration_ms",1).put("no_speech",false).toString())
        assertTrue(runCatching {p.finish(0)}.isFailure)
        assertTrue(runCatching {p.accept(event(3,"done").toString())}.isFailure)
    }
}
