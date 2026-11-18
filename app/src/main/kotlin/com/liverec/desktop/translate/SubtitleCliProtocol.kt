package com.liverec.desktop.translate

import org.json.JSONObject

/** Strict state machine: no file is published until exit and terminal agree. */
internal class SubtitleCliProtocol(
    private val requestId: String,
    private val buildId: String,
    private val command: String,
    private val onProgress: (String,Float)->Unit = {_,_->},
    private val expectedVersion: String? = null,
) {
    private var sequence=0L
    private var terminal: JSONObject?=null
    private var version: String?=null
    private val cues=mutableListOf<SubtitleCue>()
    private val warnings=mutableListOf<String>()
    var capabilities: JSONObject?=null
        private set
    fun accept(line: String) {
        check(terminal==null) {"字幕接口在结束后继续发送事件"}
        val e=StrictEventJson(line).parse()
        check(e.integer("protocol")==1L && e.getString("request_id")==requestId) {"字幕接口协议不匹配"}
        check(e.integer("seq")==sequence+1) {"字幕事件序号异常"}
        val v=e.getString("version")
        check(v.isNotBlank() && (expectedVersion==null || expectedVersion==v) && (version==null || version==v)) {"字幕软件版本发生变化"}
        version=v
        val kind=e.getString("kind")
        if(sequence==0L) check(kind=="hello") {"缺少字幕接口握手"}
        sequence++
        when(kind) {
            "hello" -> check(sequence==1L && e.getString("product")=="live-translator" && e.getString("build_id")==buildId && e.getString("command")==command) {"字幕接口握手不匹配"}
            "capabilities" -> {check(command=="capabilities" && capabilities==null);capabilities=e}
            "progress" -> {
                val value=e.get("fraction");check(value is Number) {"字幕进度无效"}
                val f=value.toDouble();check(f.isFinite()) {"字幕进度无效"}
                onProgress(e.getString("stage"),f.toFloat().coerceIn(0f,1f))
            }
            "warn" -> warnings+=e.getString("message")
            "cue" -> {
                check(command=="recognize")
                val s=e.integer("s");val end=e.integer("e");val x=e.getString("x");val y=e.getString("y")
                check(s>=0 && end>s && (x.isNotBlank() || y.isNotBlank())) {"字幕时间或内容无效"}
                cues+=SubtitleCue(s,end,x,y)
            }
            "done","error","cancelled" -> terminal=e
            else -> error("未知字幕事件")
        }
    }
    private fun JSONObject.integer(key: String): Long {
        val value=get(key)
        check(value is Int || value is Long) {"字幕协议整数无效：$key"}
        return (value as Number).toLong()
    }
    fun finish(exitCode: Int): SubtitleResult {
        val done=terminal ?: error("字幕进程缺少结束事件（退出码 $exitCode）")
        when(done.getString("kind")) {
            "error" -> error(done.optString("message","字幕任务失败"))
            "cancelled" -> error("字幕任务已取消")
        }
        check(exitCode==0 && done.integer("count")==cues.size.toLong() && done.integer("duration_ms")>=0) {"字幕进程结果不完整（退出码 $exitCode）"}
        check(done.get("no_speech") is Boolean && done.getBoolean("no_speech")==cues.isEmpty()) {"字幕完成状态不一致"}
        if(command=="capabilities") check(capabilities!=null) {"缺少字幕能力信息"}
        return SubtitleResult(cues.sortedBy {it.startMillis},warnings)
    }
}

/** The protocol consists of flat JSON objects with scalar fields. org.json's
 * permissive parser alone accepts single quotes and ignores trailing content. */
internal class StrictEventJson(private val text: String, private val allowNested: Boolean = false) {
    private var depth=0
    private var at=0
    private fun whitespace() {while(at<text.length && text[at] in " \t\r\n") at++}
    private fun take(c: Char): Boolean {
        whitespace()
        return if(at<text.length && text[at]==c) {at++;true} else false
    }
    private fun requireChar(c: Char) {check(take(c)) {"字幕事件不是有效 JSON"}}
    private fun string() {
        requireChar('"')
        while(at<text.length) {
            val c=text[at++]
            if(c=='"') return
            check(c>=' ') {"字幕事件包含控制字符"}
            if(c=='\\') {
                check(at<text.length) {"字幕事件字符串不完整"}
                when(text[at++]) {
                    '"','\\','/','b','f','n','r','t' -> Unit
                    'u' -> repeat(4) {
                        check(at<text.length && text[at] in "0123456789abcdefABCDEF") {"字幕事件转义无效"}
                        at++
                    }
                    else -> error("字幕事件转义无效")
                }
            }
        }
        error("字幕事件字符串不完整")
    }
    private fun value() {
        whitespace()
        check(at<text.length) {"字幕事件值缺失"}
        if(text[at]=='"') {string();return}
        if(allowNested && (text[at]=='{' || text[at]=='[')) {
            check(++depth <= 6) { "字幕 JSON 嵌套过深" }
            if(text[at]=='{') obj() else {
                requireChar('[')
                if(!take(']')) {do {value()} while(take(','));requireChar(']')}
            }
            depth--
            return
        }
        for(literal in listOf("true","false","null")) {
            if(text.startsWith(literal,at)) {at+=literal.length;return}
        }
        val match=number.find(text,at)
        check(match!=null && match.range.first==at) {"字幕事件值无效"}
        at=match.range.last+1
    }
    private fun obj() {
        requireChar('{')
        if(!take('}')) {
            do {string();requireChar(':');value()} while(take(','))
            requireChar('}')
        }
    }
    fun parse(): JSONObject {
        obj()
        whitespace()
        check(at==text.length) {"字幕事件含尾随内容"}
        return JSONObject(text)
    }
    companion object {
        private val number=Regex("-?(?:0|[1-9][0-9]*)(?:[.][0-9]+)?(?:[eE][+-]?[0-9]+)?")
    }
}
