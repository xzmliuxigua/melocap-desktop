package com.liverec.desktop.translate

import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Jobs use an immutable snapshot, including legacy installation hints. */
data class SubtitleOptions(
    val projectPath: String = "",
    val language: String = "auto",
    val translate: Boolean = false,
    val allowNetwork: Boolean = false,
    val executablePath: String = "",
)
data class SubtitleResult(val cues: List<SubtitleCue>, val warnings: List<String> = emptyList())
data class SubtitleInstallGuidance(val downloadUrl: String, val message: String)
const val SUBTITLE_TRANSLATOR_RELEASES = "https://github.com/xzm9053-alt/live-translator/releases"
fun subtitleInstallGuidance(available: Boolean): SubtitleInstallGuidance? = if(available) null else SubtitleInstallGuidance(
    SUBTITLE_TRANSLATOR_RELEASES,"请下载安装支持字幕联动的电脑版西瓜翻译，解压后选择 LiveTranslator.exe。旧版需要升级。")

object SubtitleBridge {
    fun isAvailable(options: SubtitleOptions)=TranslatorInstallation.locate(options).status==TranslatorStatus.VERIFIED
    fun dependencyMessage(options: SubtitleOptions)=TranslatorInstallation.locate(options).message
    suspend fun recognize(video: File, options: SubtitleOptions, onProgress: (String,Float)->Unit = {_,_->}): SubtitleResult = withContext(Dispatchers.IO) {
        require(video.isFile) {"视频不存在"}
        val state=TranslatorInstallation.detect(options)
        check(state.ready) {state.message}
        execute(state,"recognize",6*60*60*1000L,onProgress) { events,cancel,id ->
            buildList {
                addAll(command(state,"recognize",events,id))
                addAll(listOf("--cancel-file",cancel.absolutePath,"--video",video.absolutePath,"--language",options.language))
                if(options.translate) add("--translate")
                if(options.allowNetwork) add("--allow-network")
            }
        }.first
    }
    internal suspend fun probe(state: TranslatorState): JSONObject = execute(state,"capabilities",30000) {events,_,id ->
        command(state,"capabilities",events,id)
    }.second ?: error("缺少字幕能力信息")

    private fun command(state: TranslatorState, action: String, events: File, id: String)=listOf(
        state.executable!!.absolutePath,"--liverec-cli",action,"--protocol","1","--request-id",id,"--events",events.absolutePath)

    private suspend fun execute(state: TranslatorState, action: String, timeout: Long,
        progress: (String,Float)->Unit = {_,_->}, args: (File,File,String)->List<String>): Pair<SubtitleResult,JSONObject?> {
        val dir=Files.createTempDirectory("liverec-subtitle-").toFile()
        val events=File(dir,"events.jsonl").apply {createNewFile()}
        val cancel=File(dir,"cancel")
        val id=UUID.randomUUID().toString()
        val parser=SubtitleCliProtocol(id,state.buildId,action,progress,expectedVersion=state.version)
        try {
            val result=runProcess(args(events,cancel,id),events,cancel,timeout,parser)
            return result to parser.capabilities
        } finally {dir.deleteRecursively()}
    }

    internal suspend fun runProcess(command: List<String>, events: File, cancel: File, timeoutMillis: Long,
        parser: SubtitleCliProtocol): SubtitleResult = withContext(Dispatchers.IO) {
        var proc: Process?=null
        val descendants=linkedMapOf<Long,ProcessHandle>()
        try {
            val process=ProcessBuilder(command).directory(events.parentFile)
                .redirectOutput(File(events.parentFile,"stdout.log"))
                .redirectError(File(events.parentFile,"stderr.log")).start()
            proc=process
            RandomAccessFile(events,"r").use {file ->
                val partial=java.io.ByteArrayOutputStream()
                val buffer=ByteArray(8192)
                suspend fun drain() {
                    val taskContext=currentCoroutineContext()
                    // A writer may keep appending forever. Bound a pass, then
                    // return to process tracking and the timeout suspension.
                    val end=minOf(file.length(),file.filePointer+64*1024)
                    while(file.filePointer<end) {
                        taskContext.ensureActive()
                        val count=file.read(buffer)
                        if(count<=0) break
                        for(i in 0 until count) {
                            if(buffer[i]==10.toByte()) {
                                taskContext.ensureActive()
                                val line=Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(partial.toByteArray())).toString();partial.reset()
                                check(line.isNotBlank()) {"空字幕事件"}
                                parser.accept(line)
                            } else {
                                check(partial.size()<4*1024*1024) {"字幕事件超出大小限制"}
                                partial.write(buffer[i].toInt())
                            }
                        }
                    }
                }
                val completed=withTimeoutOrNull(timeoutMillis) {
                    while(process.isAlive) {
                        process.toHandle().descendants().use { stream -> stream.forEach {descendants[it.pid()]=it} }
                        drain()
                        delay(50)
                    }
                    while(file.filePointer<file.length()) {drain();yield()}
                    true
                }
                check(completed==true) {"字幕任务超时，请重试或检查西瓜翻译"}
                check(partial.size()==0) {"字幕事件末行不完整"}
            }
            parser.finish(process.exitValue())
        } finally {
            proc?.let { process ->
                withContext(NonCancellable+Dispatchers.IO) {
                    if(process.isAlive) {
                        runCatching {cancel.writeText("cancel",Charsets.UTF_8)}
                        process.toHandle().descendants().use { stream -> stream.forEach {descendants[it.pid()]=it} }
                        if(!process.waitFor(800,TimeUnit.MILLISECONDS)) {
                            process.toHandle().descendants().use { stream -> stream.forEach {descendants[it.pid()]=it} }
                            descendants.values.toList().asReversed().forEach {it.destroyForcibly()}
                            process.destroyForcibly()
                            process.waitFor(2,TimeUnit.SECONDS)
                        }
                    }
                    // A parent can exit during graceful cancellation or on a crash.
                    // Retain previously observed handles so orphaned workers are reclaimed too.
                    descendants.values.filter {it.isAlive}.forEach {it.destroyForcibly()}
                    val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(2)
                    while(descendants.values.any {it.isAlive} && System.nanoTime()<deadline) delay(25)

                }
            }
        }
    }
}
